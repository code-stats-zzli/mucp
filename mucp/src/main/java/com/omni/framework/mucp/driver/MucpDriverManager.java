package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MUCP 驱动管理器：JDBC DriverManager 的对应物，处在六步模板的 LOAD_DRIVER / GET_CONNECTION 两步。
 *
 * <p>只做驱动侧的事：URL 提示 → 目录匹配真实驱动 → 加载依赖（去重）→ {@code MucpDriver.getConnection}。
 * 探测补全、会话构建、能力执行都在上层（MucpConnectorBuilder / MucpConnector），本类不越界。</p>
 *
 * <p>LOAD_DRIVER 去重：按驱动 id 缓存已加载的底层 Class；download 来源按 sha256 去重，
 * 同一 jar 只下载/加载一次。</p>
 */
public class MucpDriverManager {

    private static final Logger LOG = LoggerFactory.getLogger(MucpDriverManager.class);

    private final MucpConfig config;
    private final Map<String, Class<?>> loadedClasses = new ConcurrentHashMap<String, Class<?>>();
    private final Map<String, String> loadedJars = new ConcurrentHashMap<String, String>();

    public MucpDriverManager(MucpConfig config) {
        this.config = config;
    }

    /** LOAD_DRIVER：确保真实依赖存在（类路径 / 下载 / 自定义），已加载的不重复。 */
    public Class<?> load(DriverDescriptor descriptor) throws MucpException {
        if (descriptor == null || descriptor.getDriver() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动未注册");
        }
        verifyIfNeeded(descriptor);
        String cacheKey = descriptor.getId();
        Class<?> cached = loadedClasses.get(cacheKey);
        if (cached != null) {
            LOG.debug("driver already loaded id={} class={}", cacheKey, cached.getName());
            return cached;
        }
        Class<?> loaded = descriptor.getDriver().load();
        if (loaded != null) {
            loadedClasses.put(cacheKey, loaded);
            LOG.info("driver loaded id={} class={} source={}",
                    descriptor.getId(), loaded.getName(), descriptor.getSource());
        }
        return loaded;
    }

    /** LOAD_DRIVER：按解析结果取驱动描述符并加载。 */
    public DriverDescriptor load(ResolvedEndpoint resolved) throws MucpException {
        DriverDescriptor descriptor = config.driverRegistry().descriptor(resolved.getMucpDriverId());
        if (descriptor == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动未注册: " + resolved.getMucpDriverId());
        }
        load(descriptor);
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
            LOG.debug("driver jar reused sha256={} id={}", descriptor.getSha256(), descriptor.getId());
            return;
        }
        IntegrityVerifier.verify(descriptor, config.getSigningSecret());
        loadedJars.put(descriptor.getSha256(), descriptor.getId());
    }

    /** GET_CONNECTION：委托真实 MucpDriver 建立底层连接。 */
    public Connection getConnection(DriverDescriptor descriptor, Endpoint endpoint,
                                    ConnectorConfig connectorConfig) throws MucpException {
        if (descriptor == null || descriptor.getDriver() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动未注册");
        }
        return descriptor.getDriver().getConnection(endpoint, connectorConfig);
    }

    /** URL 提示名 → 目录匹配真实驱动；提示可写大类、小类或驱动 id，缺失靠端口/默认补全。 */
    public ResolvedEndpoint resolve(MucpUrl url, Map<String, String> props) throws MucpException {
        MucpConfig.EndpointConfig adhoc = new MucpConfig.EndpointConfig();
        adhoc.setEndpoint(url.getHost());
        adhoc.setPort(url.getPort());
        adhoc.setUrl(url.isMucpScheme() ? url.getRaw() : null);
        Map<String, String> safe = props == null ? Collections.<String, String>emptyMap() : props;
        applyHint(adhoc, url.getHint(), config.getCatalog());
        String credential = safe.get("credential");
        if (credential == null) {
            credential = safe.get("credentialRef");
        }
        if (credential == null) {
            credential = url.getParams().get("credential");
        }
        adhoc.setCredential(credential);
        if (safe.containsKey("driver")) {
            adhoc.setMucpDriver(safe.get("driver"));
        }
        if (safe.containsKey("systemType") || safe.containsKey("system")) {
            adhoc.setSystem(safe.containsKey("systemType") ? safe.get("systemType") : safe.get("system"));
        }
        if (safe.containsKey("connector")) {
            adhoc.setConnector(safe.get("connector"));
        }
        if (safe.containsKey("auth")) {
            adhoc.setAuth(safe.get("auth"));
        }
        if (safe.containsKey("version")) {
            adhoc.setVersion(safe.get("version"));
        }
        return com.omni.framework.mucp.resolver.EndpointResolver.resolve("adhoc", adhoc,
                config.getCatalog());
    }

    /** 协议位提示：大类=connector，小类=system，驱动 id=直接指定；都识别不了则留空靠端口指纹。 */
    private static void applyHint(MucpConfig.EndpointConfig adhoc, String hint, MucpCatalog catalog) {
        if (hint == null || hint.trim().isEmpty()) {
            return;
        }
        String value = hint.trim();
        if (catalog.connector(value) != null) {
            adhoc.setConnector(value);
        } else if (catalog.connectorOfSystem(value) != null) {
            adhoc.setSystem(value);
        } else if (catalog.driver(value) != null) {
            adhoc.setMucpDriver(value);
        }
    }

    /** 诊断：已加载驱动 id 快照。 */
    public Collection<String> loadedDrivers() {
        return Collections.unmodifiableCollection(loadedClasses.keySet());
    }
}
