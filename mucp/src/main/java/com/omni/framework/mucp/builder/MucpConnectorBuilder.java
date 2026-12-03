package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.connector.support.DefaultMucpConnector;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.MucpDriverManager;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
import com.omni.framework.mucp.session.DefaultMucpSessionManager;
import com.omni.framework.mucp.session.MucpSessionManager;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.util.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内部编排器：执行 MUCP 六步骤模板。
 *
 * <p>PROBE → RESOLVE → VERIFY → LOAD_DRIVER → AUTH → GET_CONNECTION。
 * HANDOFF 不在本类职责内——那是上层应用拿到活连接之后的事。</p>
 *
 * <p>持有 {@link MucpConfig}（配置 + 目录 + 全部注册器），产出 {@link MucpConnector}
 * 活连接并注册到 {@link MucpSessionManager}。</p>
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

    /** 六步骤模板：URL + props → 活连接（已注册会话）。 */
    public MucpConnector build(MucpUrl url, Map<String, String> props) throws MucpException {
        long started = System.currentTimeMillis();
        List<String> trace = new ArrayList<String>();

        // URL → 解析结果（提示名 + 端口指纹 → 小类 → 大类连接器 → 真实驱动）
        ResolvedEndpoint resolved = driverManager.resolve(url, props);
        trace.add(JsonUtil.write(resolved.toMap()));

        Endpoint endpoint = Endpoint.of(resolved.getHost(), resolved.getPort());
        String connectorType = resolved.getConnectorId();
        ConnectorSpi capability = config.connectorRegistry().get(connectorType);
        if (capability == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接器未加载: " + connectorType);
        }
        ConnectorConfig connectorConfig = buildConnectorConfig(resolved);

        // 1) PROBE：连上去确认协议；探测不出时回落到解析结果
        SystemDescriptor descriptor = probe(endpoint, connectorType, resolved, capability, connectorConfig);
        trace.add(descriptor.toJson());

        // 2) RESOLVE：连接器能力清单 + manifest 合法性
        ConnectorManifest manifest = config.connectorResolver().resolve(descriptor);
        IntegrityVerifier.validate(manifest);
        trace.add(JsonUtil.write(resolveMessage(manifest)));

        // 3) VERIFY：驱动描述符签名/摘要校验（download 来源在 LOAD_DRIVER 再做包校验）
        DriverDescriptor driverDescriptor = config.driverRegistry().descriptor(resolved.getMucpDriverId());
        if (driverDescriptor == null || driverDescriptor.getDriver() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动未注册: " + resolved.getMucpDriverId());
        }
        IntegrityVerifier.verify(driverDescriptor, config.getSigningSecret());

        // 4) LOAD_DRIVER：确保真实依赖存在（类路径 / 下载 / 自定义），已加载的去重
        driverManager.load(driverDescriptor);

        // 5) AUTH：凭证注入 + 授权，拿到 token/cookie 引用
        Connection nativeConnection = driverManager.getConnection(driverDescriptor, endpoint, connectorConfig);
        if (nativeConnection instanceof ManagedConnection) {
            ((ManagedConnection) nativeConnection).setDriverKey(driverDescriptor.getId());
        }
        AuthResult authResult = config.authBroker().authenticate(
                driverDescriptor.getDriver(), nativeConnection, resolved.getCredentialRef(), connectorConfig);

        // 6) GET_CONNECTION：会话 + 活连接，注册进 SessionManager（HANDOFF 留给上层）
        MucpSession session = createSession(descriptor, authResult, endpoint, resolved, connectorType, nativeConnection);
        trace.add(JsonUtil.write(sessionMessage(session)));

        MucpConnector connection = new DefaultMucpConnector(
                config, nativeConnection, capability, session, connectorConfig, driverDescriptor.getId());
        sessionManager.register(session, connection);

        long elapsed = System.currentTimeMillis() - started;
        LOG.info("connector build done system={} connector={} driver={} session={} steps=6 elapsedMs={}",
                resolved.getSystemKey(), connectorType, driverDescriptor.getId(),
                session.getSessionId(), elapsed);
        return connection;
    }

    private SystemDescriptor probe(Endpoint endpoint, String connectorType, ResolvedEndpoint resolved,
                                   ConnectorSpi capability, ConnectorConfig connectorConfig) {
        SystemDescriptor descriptor = config.probeEngine().probe(endpoint, connectorType, connectorConfig);
        if ("unknown".equalsIgnoreCase(descriptor.getSystemType())) {
            descriptor = new SystemDescriptor(resolved.getSystemKey(), resolved.getProtocol(),
                    resolved.getVersion(), 100);
            descriptor.setConnector(connectorType);
            if (capability.manifest() != null) {
                descriptor.setConnectorVersion(capability.manifest().getVersion());
            }
        }
        return descriptor;
    }

    private ConnectorConfig buildConnectorConfig(ResolvedEndpoint resolved) {
        Map<String, String> options = new LinkedHashMap<String, String>();
        put(options, "systemType", resolved.getSystemKey());
        put(options, "protocol", resolved.getProtocol());
        put(options, "homeUrl", resolved.getHomeUrl());
        put(options, "subsystem", resolved.getSubsystem());
        put(options, "driverClass", resolved.getDriverClassName());
        if ("database-connector".equals(resolved.getConnectorId())) {
            put(options, "databaseType", resolved.getSystemKey());
        }
        if (resolved.getSendHost() != null) {
            put(options, "send.host", resolved.getSendHost());
            put(options, "send.protocol", resolved.getSendProtocol());
            if (resolved.getSendPort() != null) {
                put(options, "send.port", String.valueOf(resolved.getSendPort()));
            }
        }
        ConnectorConfig cfg = new ConnectorConfig(config.isMock(), config.getRequestTimeoutMs(), options);
        String strategyId = resolved.getAuth();
        if (strategyId != null && !strategyId.trim().isEmpty()) {
            AuthStrategy strategy = config.authStrategyRegistry().get(strategyId);
            cfg.setAuthStrategy(strategy);
        }
        return cfg;
    }

    private MucpSession createSession(SystemDescriptor descriptor, AuthResult authResult, Endpoint endpoint,
                                      ResolvedEndpoint resolved, String connectorType, Connection nativeConnection)
            throws MucpException {
        MucpSession session = config.sessionManager().create(descriptor, authResult, endpoint,
                resolved.getCredentialRef(), nativeConnection.id());
        session.setConnector(connectorType);
        session.setAuthScheme(authResult.getAuthScheme());
        // 授权态只留在内存会话，供数据面连接器注入请求
        session.setAuthToken(authResult.getTokenRef());
        if ("form-cookie".equalsIgnoreCase(authResult.getAuthScheme())
                || "cookie".equalsIgnoreCase(authResult.getAuthScheme())) {
            session.setCookie(authResult.getTokenRef());
        }
        return session;
    }

    public MucpSessionManager sessionManager() {
        return sessionManager;
    }

    public MucpDriverManager driverManager() {
        return driverManager;
    }

    private static void put(Map<String, String> options, String key, String value) {
        if (value != null && !value.trim().isEmpty()) {
            options.put(key, value);
        }
    }

    private static Map<String, Object> resolveMessage(ConnectorManifest manifest) {
        Map<String, Object> message = new LinkedHashMap<String, Object>();
        message.put("type", "mucp.connector.resolve");
        message.put("connector", manifest.getId());
        message.put("version", manifest.getVersion());
        message.put("protocols", manifest.getProtocols());
        message.put("systemTypes", manifest.getSystemTypes());
        return message;
    }

    private static Map<String, Object> sessionMessage(MucpSession session) {
        Map<String, Object> message = new LinkedHashMap<String, Object>();
        message.put("type", "mucp.session.created");
        message.put("sessionId", session.getSessionId());
        message.put("systemType", session.getSystemType());
        message.put("capabilitiesEndpoint", session.getCapabilitiesEndpoint());
        return message;
    }
}
