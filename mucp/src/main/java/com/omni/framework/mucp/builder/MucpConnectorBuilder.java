package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.MucpDriverManager;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.resolver.EndpointResolver;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
import com.omni.framework.mucp.session.DefaultMucpSessionManager;
import com.omni.framework.mucp.session.MucpSessionManager;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Properties;

/**
 * 内部编排器：MUCP 六步模板。
 *
 * <pre>
 *   1 PARSE    解析 URL（裸端点 / mucp: 协议 URL）
 *   2 PROBE    目录匹配 + 探针确认，结果只"补充或修正 URL"，不产出传输对象
 *   3 VERIFY   驱动描述符签名校验
 *   4 LOAD     加载真实依赖（类路径 / 下载 / 自定义），已加载去重
 *   5 CONNECT  MucpDriverManager.getConnection(url, props) —— 建连与授权在内完成
 *   6 SESSION  创建会话并交给 MucpSessionManager 托管
 * </pre>
 *
 * <p>上层拿到的 {@link MucpConnector} 一定已授权成功；HANDOFF 不在本类职责内。</p>
 */
public class MucpConnectorBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(MucpConnectorBuilder.class);

    private final MucpConfig config;
    private final MucpDriverManager driverManager;
    private final MucpSessionManager sessionManager;

    public MucpConnectorBuilder(MucpConfig config) {
        this(config, new MucpDriverManager(config), new DefaultMucpSessionManager(config));
    }

    public MucpConnectorBuilder(MucpConfig config, MucpDriverManager driverManager,
                                MucpSessionManager sessionManager) {
        this.config = config;
        this.driverManager = driverManager;
        this.sessionManager = sessionManager;
    }

    /** 六步模板：URL + props → 已授权活连接（会话已托管）。 */
    public MucpConnector build(String url, Properties props) throws MucpException {
        long started = System.currentTimeMillis();

        MucpUrl parsed = parse(url);                                 // 1 PARSE
        MucpUrl resolved = probe(parsed, props);                     // 2 PROBE
        DriverDescriptor driver = verify(resolved);                  // 3 VERIFY
        driverManager.load(driver);                                  // 4 LOAD
        MucpConnector connector = driverManager.getConnection(resolved, props);  // 5 CONNECT（含 AUTH）
        openSession(connector);                                      // 6 SESSION

        LOG.info("connector built system={} connector={} driver={} session={} elapsedMs={}",
                resolved.getSystemType(), resolved.getConnectorId(), driver.getId(),
                connector.session() == null ? null : connector.session().getSessionId(),
                System.currentTimeMillis() - started);
        return connector;
    }

    /** 1) PARSE：只拆 URL，不做任何推断。 */
    private MucpUrl parse(String url) {
        return MucpUrl.parse(url);
    }

    /**
     * 2) PROBE：目录匹配 + 探针确认，把结论写回 URL。
     * 探测只补充或修正信息，URL 仍是唯一向下传递的载体。
     */
    private MucpUrl probe(MucpUrl url, Properties props) throws MucpException {
        ResolvedEndpoint resolved = resolve(url, props);
        MucpUrl probed = url
                .withResolved(resolved.getConnectorId(), resolved.getSystemKey(),
                        resolved.getMucpDriverId(), resolved.getVersion(),
                        resolved.getCredentialRef(), resolved.getAuth(), resolved.getHomeUrl())
                .withPort(resolved.getPort())
                .withParam("driverClass", resolved.getDriverClassName());

        SystemDescriptor descriptor = config.probeEngine().probe(
                probed.endpoint(), probed.getConnectorId(), probeConfig(probed));
        LOG.debug("probe system={} protocol={} confidence={}",
                descriptor.getSystemType(), descriptor.getProtocol(), descriptor.getConfidence());
        return probed;
    }

    /** 目录解析：端点 hint / props / 端口指纹三者合起来判定 connector、system、driver。 */
    private ResolvedEndpoint resolve(MucpUrl url, Properties props) throws MucpException {
        MucpConfig.EndpointConfig endpoint = new MucpConfig.EndpointConfig();
        endpoint.setEndpoint(url.getHost());
        endpoint.setPort(url.getPort());
        endpoint.setUrl(url.isMucpScheme() ? url.getRaw() : null);
        endpoint.setCredential(credentialRef(url, props));
        applyHint(endpoint, url.getHint());
        applyProps(endpoint, props);
        return EndpointResolver.resolve("adhoc", endpoint, config.getCatalog());
    }

    /** 3) VERIFY：驱动描述符必须存在且通过签名校验。 */
    private DriverDescriptor verify(MucpUrl url) throws MucpException {
        DriverDescriptor descriptor = config.driverRegistry().descriptor(url.getDriverId());
        if (descriptor == null || descriptor.getDriver() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动未注册: " + url.getDriverId());
        }
        IntegrityVerifier.verify(descriptor, config.getSigningSecret());
        return descriptor;
    }

    /** 6) SESSION：会话由 MucpSessionManager 创建并托管，1:1 绑定活连接。 */
    private MucpSession openSession(MucpConnector connector) throws MucpException {
        return sessionManager.open(connector);
    }

    private ConnectorConfig probeConfig(MucpUrl url) {
        java.util.Map<String, String> options = new java.util.LinkedHashMap<String, String>();
        if (url.getHomeUrl() != null && !url.getHomeUrl().trim().isEmpty()) {
            options.put("homeUrl", url.getHomeUrl());
        }
        return new ConnectorConfig(config.isMock(), config.getRequestTimeoutMs(), options);
    }

    private static String credentialRef(MucpUrl url, Properties props) {
        String value = props == null ? null : props.getProperty("credential");
        if (value == null) {
            value = props == null ? null : props.getProperty("credentialRef");
        }
        return value == null ? url.param("credential") : value;
    }

    /** 协议位提示：大类=connector，小类=system，驱动 id=直接指定；识别不了则留空靠端口指纹。 */
    private void applyHint(MucpConfig.EndpointConfig endpoint, String hint) {
        if (hint == null || hint.trim().isEmpty()) {
            return;
        }
        String value = hint.trim();
        if (config.getCatalog().connector(value) != null) {
            endpoint.setConnector(value);
        } else if (config.getCatalog().connectorOfSystem(value) != null) {
            endpoint.setSystem(value);
        } else if (config.getCatalog().driver(value) != null) {
            endpoint.setMucpDriver(value);
        }
    }

    private static void applyProps(MucpConfig.EndpointConfig endpoint, Properties props) {
        if (props == null) {
            return;
        }
        String driver = props.getProperty("driver");
        if (driver != null) {
            endpoint.setMucpDriver(driver);
        }
        String system = props.getProperty("systemType");
        if (system == null) {
            system = props.getProperty("system");
        }
        if (system != null) {
            endpoint.setSystem(system);
        }
        String connector = props.getProperty("connector");
        if (connector != null) {
            endpoint.setConnector(connector);
        }
        String auth = props.getProperty("auth");
        if (auth != null) {
            endpoint.setAuth(auth);
        }
        String version = props.getProperty("version");
        if (version != null) {
            endpoint.setVersion(version);
        }
    }

    public MucpSessionManager sessionManager() {
        return sessionManager;
    }

    public MucpDriverManager driverManager() {
        return driverManager;
    }
}
