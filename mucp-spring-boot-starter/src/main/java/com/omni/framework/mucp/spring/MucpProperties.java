package com.omni.framework.mucp.spring;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spring Boot 配置入口：application.yml 中所有 {@code mucp.*} 属性绑定到这里。
 *
 * <p>覆盖优先级：内置 mucp-default.yml &lt; application.yml &lt; profile / 环境变量
 * &lt; MucpDriverCustomizer 编程式覆盖 &lt; 用户自定义 @Bean。</p>
 *
 * <p>标量字段使用包装类型且默认 null，只有显式配置才覆盖下层；集合按 key 覆盖同名项。</p>
 */
@ConfigurationProperties(prefix = "mucp")
public class MucpProperties {

    /** 基础配置来源；classpath:mucp-default.yml / file:/path/to.yml / 空字符串表示不加载。 */
    private String baseConfig = "classpath:mucp-default.yml";

    private Runtime runtime = new Runtime();
    private Registry registry = new Registry();
    private List<Fingerprint> fingerprints = new ArrayList<Fingerprint>();
    private List<Driver> drivers = new ArrayList<Driver>();
    /** 公共驱动配置：按 id 定义一次，端点引用。 */
    private List<Driver> driverConfigs = new ArrayList<Driver>();
    /** 大类驱动：id/class 匹配、无版本、内建兜底。 */
    private List<FamilyDriver> familyDrivers = new ArrayList<FamilyDriver>();
    private List<AuthStrategy> authStrategies = new ArrayList<AuthStrategy>();
    private Map<String, Endpoint> endpoints = new LinkedHashMap<String, Endpoint>();
    private Map<String, Credential> credentials = new LinkedHashMap<String, Credential>();

    public static class Runtime {
        private Boolean mock;
        private Integer requestTimeoutMs;
        private Integer sessionTtlMinutes;
        private String mcpServer;

        public Boolean getMock() { return mock; }
        public void setMock(Boolean mock) { this.mock = mock; }
        public Integer getRequestTimeoutMs() { return requestTimeoutMs; }
        public void setRequestTimeoutMs(Integer requestTimeoutMs) { this.requestTimeoutMs = requestTimeoutMs; }
        public Integer getSessionTtlMinutes() { return sessionTtlMinutes; }
        public void setSessionTtlMinutes(Integer sessionTtlMinutes) { this.sessionTtlMinutes = sessionTtlMinutes; }
        public String getMcpServer() { return mcpServer; }
        public void setMcpServer(String mcpServer) { this.mcpServer = mcpServer; }
    }

    public static class Registry {
        private String signingSecret;

        public String getSigningSecret() { return signingSecret; }
        public void setSigningSecret(String signingSecret) { this.signingSecret = signingSecret; }
    }

    public static class Fingerprint {
        private String name;
        private Integer port;
        private Integer portMin;
        private Integer portMax;
        private String systemType;
        private String protocol;
        private String bannerContains;
        private Integer confidence;
        private Integer priority;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public Integer getPort() { return port; }
        public void setPort(Integer port) { this.port = port; }
        public Integer getPortMin() { return portMin; }
        public void setPortMin(Integer portMin) { this.portMin = portMin; }
        public Integer getPortMax() { return portMax; }
        public void setPortMax(Integer portMax) { this.portMax = portMax; }
        public String getSystemType() { return systemType; }
        public void setSystemType(String systemType) { this.systemType = systemType; }
        public String getProtocol() { return protocol; }
        public void setProtocol(String protocol) { this.protocol = protocol; }
        public String getBannerContains() { return bannerContains; }
        public void setBannerContains(String bannerContains) { this.bannerContains = bannerContains; }
        public Integer getConfidence() { return confidence; }
        public void setConfidence(Integer confidence) { this.confidence = confidence; }
        public Integer getPriority() { return priority; }
        public void setPriority(Integer priority) { this.priority = priority; }
    }

    public static class Driver {
        private String id;
        private String className;
        private String version;
        private String driverClass;
        private String databaseType;
        private String connectorType;
        private String source;
        private String location;
        private String sha256;
        private String signature;
        private String jdbcDriver;
        private String username;
        private String password;
        private List<String> systemTypes = new ArrayList<String>();
        private List<String> protocols = new ArrayList<String>();
        private Integer priority;
        private Boolean enabled;
        private String authStrategy;
        private String query;
        private java.util.Map<String, String> options = new LinkedHashMap<String, String>();

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getClassName() { return className; }
        public void setClassName(String className) { this.className = className; }
        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }
        public String getDriverClass() { return driverClass; }
        public void setDriverClass(String driverClass) { this.driverClass = driverClass; }
        public String getDatabaseType() { return databaseType; }
        public void setDatabaseType(String databaseType) { this.databaseType = databaseType; }
        public String getConnectorType() { return connectorType; }
        public void setConnectorType(String connectorType) { this.connectorType = connectorType; }
        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public String getLocation() { return location; }
        public void setLocation(String location) { this.location = location; }
        public String getSha256() { return sha256; }
        public void setSha256(String sha256) { this.sha256 = sha256; }
        public String getSignature() { return signature; }
        public void setSignature(String signature) { this.signature = signature; }
        public String getJdbcDriver() { return jdbcDriver; }
        public void setJdbcDriver(String jdbcDriver) { this.jdbcDriver = jdbcDriver; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public List<String> getSystemTypes() { return systemTypes; }
        public void setSystemTypes(List<String> systemTypes) { this.systemTypes = systemTypes; }
        public List<String> getProtocols() { return protocols; }
        public void setProtocols(List<String> protocols) { this.protocols = protocols; }
        public Integer getPriority() { return priority; }
        public void setPriority(Integer priority) { this.priority = priority; }
        public Boolean getEnabled() { return enabled; }
        public void setEnabled(Boolean enabled) { this.enabled = enabled; }
        public String getAuthStrategy() { return authStrategy; }
        public void setAuthStrategy(String authStrategy) { this.authStrategy = authStrategy; }
        public String getQuery() { return query; }
        public void setQuery(String query) { this.query = query; }
        public java.util.Map<String, String> getOptions() { return options; }
        public void setOptions(java.util.Map<String, String> options) { this.options = options; }
    }

    /** 大类驱动：靠 id 或 class 匹配，没有版本概念。 */
    public static class FamilyDriver {
        private String id;
        private String className;
        private String connectorType;
        private String authStrategy;
        private Integer priority;
        private Boolean enabled;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getClassName() { return className; }
        public void setClassName(String className) { this.className = className; }
        public String getConnectorType() { return connectorType; }
        public void setConnectorType(String connectorType) { this.connectorType = connectorType; }
        public String getAuthStrategy() { return authStrategy; }
        public void setAuthStrategy(String authStrategy) { this.authStrategy = authStrategy; }
        public Integer getPriority() { return priority; }
        public void setPriority(Integer priority) { this.priority = priority; }
        public Boolean getEnabled() { return enabled; }
        public void setEnabled(Boolean enabled) { this.enabled = enabled; }
    }

    public static class AuthStrategy {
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

    public static class Endpoint {
        private String endpoint;
        private Integer port;
        private String url;
        private String driver;
        private String connector;
        private String credential;
        private String credentialRef;
        private String systemType;
        private String homeUrl;
        private String authStrategy;
        private String driverConfig;

        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public Integer getPort() { return port; }
        public void setPort(Integer port) { this.port = port; }
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getDriver() { return driver; }
        public void setDriver(String driver) { this.driver = driver; }
        public String getConnector() { return connector; }
        public void setConnector(String connector) { this.connector = connector; }
        public String getCredential() { return credential; }
        public void setCredential(String credential) { this.credential = credential; }
        public String getCredentialRef() { return credentialRef; }
        public void setCredentialRef(String credentialRef) { this.credentialRef = credentialRef; }
        public String getSystemType() { return systemType; }
        public void setSystemType(String systemType) { this.systemType = systemType; }
        public String getHomeUrl() { return homeUrl; }
        public void setHomeUrl(String homeUrl) { this.homeUrl = homeUrl; }
        public String getAuthStrategy() { return authStrategy; }
        public void setAuthStrategy(String authStrategy) { this.authStrategy = authStrategy; }
        public String getDriverConfig() { return driverConfig; }
        public void setDriverConfig(String driverConfig) { this.driverConfig = driverConfig; }
    }

    public static class Credential {
        private String type;
        private String username;
        private String secret;

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
    }

    public String getBaseConfig() { return baseConfig; }
    public void setBaseConfig(String baseConfig) { this.baseConfig = baseConfig; }
    public Runtime getRuntime() { return runtime; }
    public void setRuntime(Runtime runtime) { this.runtime = runtime; }
    public Registry getRegistry() { return registry; }
    public void setRegistry(Registry registry) { this.registry = registry; }
    public List<Fingerprint> getFingerprints() { return fingerprints; }
    public void setFingerprints(List<Fingerprint> fingerprints) { this.fingerprints = fingerprints; }
    public List<Driver> getDrivers() { return drivers; }
    public void setDrivers(List<Driver> drivers) { this.drivers = drivers; }
    public List<Driver> getDriverConfigs() { return driverConfigs; }
    public void setDriverConfigs(List<Driver> driverConfigs) { this.driverConfigs = driverConfigs; }
    public List<FamilyDriver> getFamilyDrivers() { return familyDrivers; }
    public void setFamilyDrivers(List<FamilyDriver> familyDrivers) { this.familyDrivers = familyDrivers; }
    public List<AuthStrategy> getAuthStrategies() { return authStrategies; }
    public void setAuthStrategies(List<AuthStrategy> authStrategies) { this.authStrategies = authStrategies; }
    public Map<String, Endpoint> getEndpoints() { return endpoints; }
    public void setEndpoints(Map<String, Endpoint> endpoints) { this.endpoints = endpoints; }
    public Map<String, Credential> getCredentials() { return credentials; }
    public void setCredentials(Map<String, Credential> credentials) { this.credentials = credentials; }
}
