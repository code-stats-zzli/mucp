package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.connector.support.DefaultMucpConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MUCP 驱动管理器：JDBC {@code DriverManager} 的对应物。
 *
 * <p>参数格式与 JDBC 一致——只收 {@code url + props}，不接收上层组装好的配置对象：
 * <pre>
 *   MucpConnector conn = driverManager.getConnection(url, props);
 * </pre>
 * 返回即意味着底层已建连、授权已成功。内部依次完成
 * {@code 认领驱动 → 加载依赖（去重）→ 建原生句柄 → 授权 → 组装活连接}。</p>
 */
public class MucpDriverManager {

    private static final Logger LOG = LoggerFactory.getLogger(MucpDriverManager.class);

    private final MucpConfig config;
    /** download 来源按 sha256 去重，同一 jar 只校验一次。 */
    private final Map<String, String> loadedJars = new ConcurrentHashMap<String, String>();

    public MucpDriverManager(MucpConfig config) {
        this.config = config;
    }

    /**
     * 取连接：url 里已带解析与探测补全的信息（connector / system / driver），
     * props 只补用户侧零散参数。返回的 {@link MucpConnector} 一定已授权成功。
     */
    public MucpConnector getConnection(MucpUrl url, Properties props) throws MucpException {
        DriverDescriptor descriptor = descriptor(url);
        load(descriptor);

        Credential credential = config.authBroker().credential(url.getCredential());
        Object nativeHandle = descriptor.getDriver().connect(url, effective(url, props), credential);

        ConnectorSpi capability = config.connectorRegistry().get(url.getConnectorId());
        if (capability == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接器未加载: " + url.getConnectorId());
        }
        ConnectorConfig connectorConfig = dataConfig(url);

        AuthResult auth = config.authBroker().authenticate(
                descriptor.getDriver(), nativeHandle, credential, url, connectorConfig);

        MucpConnector connector = new DefaultMucpConnector(
                url, nativeHandle, auth, descriptor.getDriver(), capability, connectorConfig);
        LOG.info("connection established connector={} system={} driver={} id={} auth={}",
                url.getConnectorId(), url.getSystemType(), descriptor.getId(),
                connector.id(), auth.getAuthScheme());
        return connector;
    }

    /** LOAD_DRIVER：确保真实依赖存在（类路径 / 下载 / 自定义），驱动内部按类缓存去重。 */
    public Class<?> load(DriverDescriptor descriptor) throws MucpException {
        if (descriptor == null || descriptor.getDriver() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动未注册");
        }
        verifyIfNeeded(descriptor);
        return descriptor.getDriver().load();
    }

    /** URL 里的驱动 id 就是认领依据；不再由驱动管理器做目录推断。 */
    private DriverDescriptor descriptor(MucpUrl url) throws MucpException {
        String driverId = url.getDriverId();
        if (driverId == null || driverId.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "url 未解析出驱动，请先经过解析与探测: " + url.getRaw());
        }
        DriverDescriptor descriptor = config.driverRegistry().descriptor(driverId);
        if (descriptor == null || descriptor.getDriver() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动未注册: " + driverId);
        }
        return descriptor;
    }

    /** download 来源先做签名与摘要校验，再按 sha256 去重；校验失败直接拒绝。 */
    private void verifyIfNeeded(DriverDescriptor descriptor) throws MucpException {
        if (!"download".equalsIgnoreCase(descriptor.getSource())) {
            return;
        }
        if (descriptor.getSha256() == null || descriptor.getSignature() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "download 驱动必须声明 sha256 与 signature: " + descriptor.getId());
        }
        if (loadedJars.get(descriptor.getSha256()) != null) {
            return;
        }
        IntegrityVerifier.verify(descriptor, config.getSigningSecret());
        loadedJars.put(descriptor.getSha256(), descriptor.getId());
    }

    /** 驱动只认 url + props：运行时开关与超时也放进 props，避免额外参数对象。 */
    private Properties effective(MucpUrl url, Properties props) {
        Properties merged = new Properties();
        if (props != null) {
            merged.putAll(props);
        }
        merged.setProperty("mock", String.valueOf(config.isMock()));
        merged.setProperty("timeoutMs", String.valueOf(config.getRequestTimeoutMs()));
        putIfAbsent(merged, "driverClass", url.param("driverClass"));
        putIfAbsent(merged, "databaseType", url.getSystemType());
        putIfAbsent(merged, "homeUrl", url.getHomeUrl());
        putIfAbsent(merged, "credential", url.getCredential());
        return merged;
    }

    /** 数据面配置：连接器执行能力与策略授权共用同一份可选参数。 */
    private ConnectorConfig dataConfig(MucpUrl url) {
        Map<String, String> options = new LinkedHashMap<String, String>();
        put(options, "systemType", url.getSystemType());
        put(options, "homeUrl", url.getHomeUrl());
        put(options, "databaseType", url.getSystemType());
        ConnectorConfig connectorConfig = new ConnectorConfig(
                config.isMock(), config.getRequestTimeoutMs(), options);
        AuthStrategy strategy = config.authStrategyRegistry().get(url.getAuth());
        connectorConfig.setAuthStrategy(strategy);
        return connectorConfig;
    }

    /** 诊断：已通过完整性校验的下载驱动快照。 */
    public Collection<String> loadedDrivers() {
        return loadedJars.values();
    }

    private static void putIfAbsent(Properties properties, String key, String value) {
        if (value != null && !value.trim().isEmpty() && properties.getProperty(key) == null) {
            properties.setProperty(key, value);
        }
    }

    private static void put(Map<String, String> options, String key, String value) {
        if (value != null && !value.trim().isEmpty()) {
            options.put(key, value);
        }
    }
}
