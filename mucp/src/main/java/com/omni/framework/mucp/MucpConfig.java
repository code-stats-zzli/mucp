package com.omni.framework.mucp;

import com.omni.framework.mucp.auth.ConfigCredentialVault;
import com.omni.framework.mucp.auth.CredentialVault;
import com.omni.framework.mucp.auth.MockCredentialVault;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.handoff.DefaultHandoffBridge;
import com.omni.framework.mucp.handoff.HandoffBridge;
import com.omni.framework.mucp.probe.DefaultProbeEngine;
import com.omni.framework.mucp.probe.Probe;
import com.omni.framework.mucp.probe.ProbeEngine;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MUCP 配置与容器：目录 + 端点 + 凭证 + 授权策略 + 注册器。
 *
 * <p>运行时开关（mock / 超时 / TTL / 签名密钥）不在本类，见 {@link RuntimeOptions}：
 * 一个对象只回答一类问题，配置不再五职合一。</p>
 *
 * <p>启动流程：组装配置 → 可选注入注册器 → {@code validate()} → 端点解析。
 * 注册器支持延迟初始化：纯 Java SE 场景自行扫描 SPI 建立；Spring Boot 场景注入已装配的 Bean。</p>
 */
public class MucpConfig {

    private final RuntimeOptions runtime = new RuntimeOptions();

    private MucpCatalog catalog = new MucpCatalog();
    private String configPath;
    private Map<String, EndpointConfig> endpoints = new LinkedHashMap<String, EndpointConfig>();
    private Map<String, CredentialConfig> credentials = new LinkedHashMap<String, CredentialConfig>();
    private Map<String, AuthStrategyConfig> authStrategies = new LinkedHashMap<String, AuthStrategyConfig>();
    private Map<String, ResolvedEndpoint> resolved = new LinkedHashMap<String, ResolvedEndpoint>();

    // ===== 注册器容器（延迟初始化，可被注入覆盖）=====
    private ConnectorRegistry connectorRegistry;
    private DriverRegistry driverRegistry;
    private DefaultAuthStrategyRegistry authStrategyRegistry;
    private ProbeEngine probeEngine;
    private CredentialVault credentialVault;
    private HandoffBridge handoffBridge;

    /** 运行时选项：mock / 超时 / 会话 TTL / 签名密钥 / MCP 服务地址。 */
    public RuntimeOptions runtime() { return runtime; }

    /** 启动校验：运行时参数 + 目录（驱动绑定、唯一性、默认驱动）。 */
    public void validate() {
        runtime.validate();
        catalog.validate();
        refreshAuthStrategies();
    }

    /** 目录中的授权策略转成注册表视图。 */
    public void refreshAuthStrategies() {
        Map<String, AuthStrategyConfig> strategies = new LinkedHashMap<String, AuthStrategyConfig>();
        for (MucpCatalog.AuthStrategy strategy : catalog.authStrategies()) {
            AuthStrategyConfig item = new AuthStrategyConfig();
            item.setId(strategy.getId());
            item.setClassName(strategy.getClassName());
            item.setDescription(strategy.getDescription());
            strategies.put(strategy.getId(), item);
        }
        this.authStrategies = strategies;
    }

    // ===== 配置访问 =====
    public MucpCatalog getCatalog() { return catalog; }
    public void setCatalog(MucpCatalog catalog) {
        this.catalog = catalog == null ? new MucpCatalog() : catalog;
        // 目录变了，指纹与连接器探测都得重建
        this.probeEngine = null;
    }
    public Map<String, ResolvedEndpoint> getResolved() { return Collections.unmodifiableMap(resolved); }
    public ResolvedEndpoint resolved(String key) { return key == null ? null : resolved.get(key); }
    public Map<String, ResolvedEndpoint> resolvedForWrite() { return resolved; }
    public void setMock(boolean mock) {
        runtime.setMock(mock);
        // mock 影响凭证兜底，换开关就换保险库
        this.credentialVault = null;
    }
    public void setRequestTimeoutMs(int requestTimeoutMs) {
        runtime.setRequestTimeoutMs(requestTimeoutMs);
    }
    public void setSessionTtlMinutes(int sessionTtlMinutes) {
        runtime.setSessionTtlMinutes(sessionTtlMinutes);
    }
    public void setMcpServer(String mcpServer) { runtime.setMcpServer(mcpServer); }
    public void setSigningSecret(String signingSecret) { runtime.setSigningSecret(signingSecret); }
    public String getConfigPath() { return configPath; }
    public void setConfigPath(String configPath) { this.configPath = configPath; }
    public Map<String, EndpointConfig> getEndpoints() { return Collections.unmodifiableMap(endpoints); }
    public Map<String, EndpointConfig> endpointsForWrite() { return endpoints; }
    public void setEndpoints(Map<String, EndpointConfig> endpoints) {
        this.endpoints = endpoints == null ? new LinkedHashMap<String, EndpointConfig>() : endpoints;
    }
    public Map<String, CredentialConfig> getCredentials() { return Collections.unmodifiableMap(credentials); }
    public Map<String, CredentialConfig> credentialsForWrite() { return credentials; }
    public void setCredentials(Map<String, CredentialConfig> credentials) {
        this.credentials = credentials == null ? new LinkedHashMap<String, CredentialConfig>() : credentials;
    }
    public Map<String, AuthStrategyConfig> getAuthStrategies() { return Collections.unmodifiableMap(authStrategies); }

    // ===== 注册器容器访问（延迟初始化）=====
    public ConnectorRegistry connectorRegistry() {
        if (connectorRegistry == null) {
            connectorRegistry = new ServiceLoaderConnectorRegistry(runtime);
        }
        return connectorRegistry;
    }
    public DriverRegistry driverRegistry() {
        if (driverRegistry == null) {
            driverRegistry = new DefaultDriverRegistry(this);
        }
        return driverRegistry;
    }
    public DefaultAuthStrategyRegistry authStrategyRegistry() {
        if (authStrategyRegistry == null) {
            authStrategyRegistry = new DefaultAuthStrategyRegistry(this);
        }
        return authStrategyRegistry;
    }
    public ProbeEngine probeEngine() {
        if (probeEngine == null) {
            // 内置 TCP 指纹探测 + 各连接器自述探测；目录替换后重建
            probeEngine = new DefaultProbeEngine(connectorRegistry(), catalog, runtime);
        }
        return probeEngine;
    }

    /** 注册自定义探测器：握手解析、证书探测、自定义指纹等，后期扩展探测能力只用这一步。 */
    public void registerProbe(Probe probe) {
        probeEngine().register(probe);
    }

    /** 凭证保险库：mock 时由装饰器补齐占位凭证，真实运行时严格校验。 */
    public CredentialVault credentialVault() {
        if (credentialVault == null) {
            credentialVault = new MockCredentialVault(new ConfigCredentialVault(this), runtime.isMock());
        }
        return credentialVault;
    }
    public HandoffBridge handoffBridge() {
        if (handoffBridge == null) {
            handoffBridge = new DefaultHandoffBridge(this);
        }
        return handoffBridge;
    }

    /** Spring Boot：注入已装配的注册器，覆盖延迟初始化的默认实现。 */
    public void bindRegistries(ConnectorRegistry connectorRegistry, DriverRegistry driverRegistry,
                               DefaultAuthStrategyRegistry authStrategyRegistry) {
        setConnectorRegistry(connectorRegistry);
        setDriverRegistry(driverRegistry);
        setAuthStrategyRegistry(authStrategyRegistry);
    }

    /** 绑定连接器注册表（探针随之重建）。 */
    public void setConnectorRegistry(ConnectorRegistry connectorRegistry) {
        if (connectorRegistry != null) {
            this.connectorRegistry = connectorRegistry;
            this.probeEngine = null;
        }
    }

    /** 绑定驱动注册表。 */
    public void setDriverRegistry(DriverRegistry driverRegistry) {
        if (driverRegistry != null) {
            this.driverRegistry = driverRegistry;
        }
    }

    /** 绑定授权策略注册表。 */
    public void setAuthStrategyRegistry(DefaultAuthStrategyRegistry authStrategyRegistry) {
        if (authStrategyRegistry != null) {
            this.authStrategyRegistry = authStrategyRegistry;
        }
    }

    /** 关闭所有外部类加载器。 */
    public void close() {
        if (driverRegistry instanceof DefaultDriverRegistry) {
            ((DefaultDriverRegistry) driverRegistry).close();
        }
    }

    // ===== 配置内部类 =====
    /** 上层端点声明：所有字段都可省略，缺的由指纹与目录补。 */
    public static class EndpointConfig {
        private String connector;
        private String system;
        private String version;
        private String endpoint;
        private Integer port;
        private String url;
        private String protocol;
        private String auth;
        private String mucpDriver;
        private String credential;
        private String credentialRef;
        private String homeUrl;
        private SendRef send;

        public String getConnector() { return connector; }
        public void setConnector(String connector) { this.connector = connector; }
        public String getSystem() { return system; }
        public void setSystem(String system) { this.system = system; }
        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }
        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public Integer getPort() { return port; }
        public void setPort(Integer port) { this.port = port; }
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getProtocol() { return protocol; }
        public void setProtocol(String protocol) { this.protocol = protocol; }
        public String getAuth() { return auth; }
        public void setAuth(String auth) { this.auth = auth; }
        public String getMucpDriver() { return mucpDriver; }
        public void setMucpDriver(String mucpDriver) { this.mucpDriver = mucpDriver; }
        public String getCredential() { return credential; }
        public void setCredential(String credential) {
            this.credential = credential;
            if (this.credentialRef == null && credential != null) {
                this.credentialRef = credential;
            }
        }
        public String getCredentialRef() { return credentialRef; }
        public void setCredentialRef(String credentialRef) { this.credentialRef = credentialRef; }
        public String getHomeUrl() { return homeUrl; }
        public void setHomeUrl(String homeUrl) { this.homeUrl = homeUrl; }
        public SendRef getSend() { return send; }
        public void setSend(SendRef send) { this.send = send; }
        public String credentialRef() {
            return credentialRef == null || credentialRef.trim().isEmpty() ? credential : credentialRef;
        }
    }

    /** 邮件发信端点声明。 */
    public static class SendRef {
        private String protocol;
        private String host;
        private Integer port;
        public String getProtocol() { return protocol; }
        public void setProtocol(String protocol) { this.protocol = protocol; }
        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public Integer getPort() { return port; }
        public void setPort(Integer port) { this.port = port; }
    }

    public static class CredentialConfig {
        private String type = "PASSWORD";
        private String username;
        private String secret;
        public boolean hasSecret() {
            return secret != null && !secret.isEmpty() && !secret.startsWith("<");
        }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
    }

    /** 授权策略描述：className 缺省时使用内置兜底策略。 */
    public static class AuthStrategyConfig {
        private String id;
        private String className;
        private String description;
        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getClassName() { return className; }
        public void setClassName(String className) { this.className = className; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
    }
}
