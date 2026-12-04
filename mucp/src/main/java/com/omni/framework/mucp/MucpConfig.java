package com.omni.framework.mucp;

import com.omni.framework.mucp.auth.AuthStrategyRegistry;
import com.omni.framework.mucp.auth.ConfigCredentialVault;
import com.omni.framework.mucp.auth.CredentialVault;
import com.omni.framework.mucp.auth.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.auth.MockCredentialVault;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.handoff.DefaultHandoffBridge;
import com.omni.framework.mucp.handoff.HandoffBridge;
import com.omni.framework.mucp.module.MucpAssembler;
import com.omni.framework.mucp.probe.DefaultProbeEngine;
import com.omni.framework.mucp.probe.Probe;
import com.omni.framework.mucp.probe.ProbeEngine;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.EndpointFacts;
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
 * <p>端点在这里存的是<b>解析事实</b>（{@link EndpointFacts}），不是原始配置：
 * 启动期算一次，运行期只读，避免每次建连重新推断。</p>
 */
public class MucpConfig {

    private final RuntimeOptions runtime = new RuntimeOptions();

    private MucpCatalog catalog = new MucpCatalog();
    private String configPath;
    private Map<String, EndpointConfig> endpoints = new LinkedHashMap<String, EndpointConfig>();
    private Map<String, CredentialConfig> credentials = new LinkedHashMap<String, CredentialConfig>();
    private Map<String, AuthStrategyConfig> authStrategies = new LinkedHashMap<String, AuthStrategyConfig>();
    private Map<String, EndpointFacts> facts = new LinkedHashMap<String, EndpointFacts>();

    // ===== 注册器容器（延迟初始化，可被注入覆盖）=====
    private ConnectorRegistry connectorRegistry;
    private DriverRegistry driverRegistry;
    private AuthStrategyRegistry authStrategyRegistry;
    private ProbeEngine probeEngine;
    private CredentialVault credentialVault;
    private HandoffBridge handoffBridge;

    /** 运行时选项：mock / 超时 / 会话 TTL / 签名密钥 / MCP 服务地址。 */
    public RuntimeOptions runtime() { return runtime; }

    /**
     * 启动校验：运行时参数 → 并入各连接器域声明 → 目录校验（驱动绑定、唯一性、默认驱动）。
     *
     * <p>先并入再校验，保证代码声明的连接器不会指向不存在的域；校验幂等，可重复调用。</p>
     */
    public void validate() {
        runtime.validate();
        MucpAssembler.mergeCatalog(catalog);
        catalog.validate();
        refreshAuthStrategies();
    }

    /** 目录中的授权策略转成注册表视图。 */
    public void refreshAuthStrategies() {
        Map<String, AuthStrategyConfig> strategies = new LinkedHashMap<String, AuthStrategyConfig>();
        for (MucpCatalog.AuthStrategy strategy : catalog.authStrategies()) {
            AuthStrategyConfig item = new AuthStrategyConfig();
            item.setId(strategy.getId());
            item.setTemplate(strategy.getTemplate());
            item.setClassName(strategy.getClassName());
            item.setDescription(strategy.getDescription());
            item.setOptions(strategy.getOptions());
            item.setFields(strategy.getFields());
            item.setHeaders(strategy.getHeaders());
            strategies.put(strategy.getId(), item);
        }
        this.authStrategies = strategies;
        if (authStrategyRegistry != null) {
            authStrategyRegistry.refresh();
        }
    }

    // ===== 配置访问 =====
    public MucpCatalog getCatalog() { return catalog; }
    public void setCatalog(MucpCatalog catalog) {
        this.catalog = catalog == null ? new MucpCatalog() : catalog;
        // 目录变了，指纹与连接器探测都得重建
        this.probeEngine = null;
    }
    public Map<String, EndpointFacts> getFacts() { return Collections.unmodifiableMap(facts); }
    public EndpointFacts fact(String key) { return key == null ? null : facts.get(key); }
    public Map<String, EndpointFacts> factsForWrite() { return facts; }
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
    public AuthStrategyRegistry authStrategyRegistry() {
        if (authStrategyRegistry == null) {
            authStrategyRegistry = new DefaultAuthStrategyRegistry(this);
        }
        return authStrategyRegistry;
    }
    public ProbeEngine probeEngine() {
        if (probeEngine == null) {
            // 内置 TCP 指纹探测 + 各连接器自述探测；目录替换后重建
            probeEngine = new DefaultProbeEngine(connectorRegistry(), catalog);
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
                               AuthStrategyRegistry authStrategyRegistry) {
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
    public void setAuthStrategyRegistry(AuthStrategyRegistry authStrategyRegistry) {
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
    /**
     * YAML / Java Bean 的端点声明形态（L1 的输入，不是运行时对象）。
     *
     * <p>它只描述用户写了什么：控制字段一律是字段，业务参数走 {@code url} 的参数段；
     * 运行时开关与探测结论都不在这里。</p>
     */
    public static class EndpointConfig {
        private String connector;
        private String system;
        private String version;
        private String endpoint;
        private Integer port;
        private String url;
        private String auth;
        private String mucpDriver;
        private String credentialRef;
        private String homeUrl;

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
        public String getAuth() { return auth; }
        public void setAuth(String auth) { this.auth = auth; }
        public String getMucpDriver() { return mucpDriver; }
        public void setMucpDriver(String mucpDriver) { this.mucpDriver = mucpDriver; }
        /** 兼容 YAML 里的 {@code credential:} 写法，与 {@code credentialRef} 是同一个字段。 */
        public String getCredential() { return credentialRef; }
        public void setCredential(String credential) { this.credentialRef = credential; }
        public String getCredentialRef() { return credentialRef; }
        public void setCredentialRef(String credentialRef) { this.credentialRef = credentialRef; }
        public String getHomeUrl() { return homeUrl; }
        public void setHomeUrl(String homeUrl) { this.homeUrl = homeUrl; }
        public String credentialRef() { return credentialRef; }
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

    /**
     * 授权策略描述：{@code template} 命中内置模板（参数化），{@code className} 反射自定义类。
     *
     * <p>两者都缺省时该条目无效——没有"猜一个"的默认，避免配置写错却静默跑偏。</p>
     */
    public static class AuthStrategyConfig {
        private String id;
        private String template;
        private String className;
        private String description;
        private Map<String, String> options = new LinkedHashMap<String, String>();
        private Map<String, String> fields = new LinkedHashMap<String, String>();
        private Map<String, String> headers = new LinkedHashMap<String, String>();

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getTemplate() { return template; }
        public void setTemplate(String template) { this.template = template; }
        public String getClassName() { return className; }
        public void setClassName(String className) { this.className = className; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public Map<String, String> getOptions() { return options; }
        public void setOptions(Map<String, String> options) {
            this.options = options == null ? new LinkedHashMap<String, String>() : options;
        }
        public Map<String, String> getFields() { return fields; }
        public void setFields(Map<String, String> fields) {
            this.fields = fields == null ? new LinkedHashMap<String, String>() : fields;
        }
        public Map<String, String> getHeaders() { return headers; }
        public void setHeaders(Map<String, String> headers) {
            this.headers = headers == null ? new LinkedHashMap<String, String>() : headers;
        }
    }
}
