package com.omni.framework.mucp;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.probe.FingerprintRule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 集中运行时配置。启动时一次性校验，失败即快速失败（fail-fast）。
 * 真实凭证只从本地 config/mucp-test.yml 注入，绝不进入代码库或日志。
 */
public class RuntimeConfig {

    private boolean mock = true;
    private int requestTimeoutMs = 5000;
    private int sessionTtlMinutes = 30;
    private String mcpServer = "mcp://mucp/local";
    private String signingSecret = "mucp-dev-signing-secret-change-me";
    private String configPath;

    private Map<String, EndpointConfig> endpoints = new LinkedHashMap<String, EndpointConfig>();
    private Map<String, CredentialConfig> credentials = new LinkedHashMap<String, CredentialConfig>();
    private final Map<String, FingerprintRule> fingerprints = new LinkedHashMap<String, FingerprintRule>();
    private final Map<String, DriverConfig> drivers = new LinkedHashMap<String, DriverConfig>();
    /** 公共驱动配置：按 id 定义一次，端点用 driverConfig 引用，避免重复输入。 */
    private final Map<String, DriverConfig> driverConfigs = new LinkedHashMap<String, DriverConfig>();
    /** 大类驱动配置：id/class 匹配、无版本概念，未配置时用内建兜底。 */
    private final Map<String, FamilyDriverConfig> familyDrivers = new LinkedHashMap<String, FamilyDriverConfig>();
    private final Map<String, AuthStrategyConfig> authStrategies = new LinkedHashMap<String, AuthStrategyConfig>();

    /** 启动校验：所有关键配置在此集中校验。 */
    public void validate() {
        if (requestTimeoutMs <= 0) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "runtime.requestTimeoutMs 必须大于 0");
        }
        if (sessionTtlMinutes <= 0) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "runtime.sessionTtlMinutes 必须大于 0");
        }
        if (signingSecret == null || signingSecret.length() < 8) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "registry.signingSecret 长度必须至少 8 位");
        }
        if (mcpServer == null || !mcpServer.startsWith("mcp://")) {
            throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_HANDOFF_FAILED,
                    "runtime.mcpServer 必须是 mcp:// 开头的 URI");
        }
        for (Map.Entry<String, EndpointConfig> entry : endpoints.entrySet()) {
            EndpointConfig ec = entry.getValue();
            if (ec == null) {
                throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                        "endpoints." + entry.getKey() + " 配置为空");
            }
            // 极简配置：端点可以只写名字/URL/凭证，由 EndpointResolver 从内置档案补全。
            // 这里只要求"能推断"的最小信息：地址、URL 或已知小类 systemType 至少其一。
            boolean hasAddress = !isBlank(ec.getEndpoint()) || !isBlank(ec.getUrl());
            boolean hasKnownType = !isBlank(ec.getSystemType())
                    && com.omni.framework.mucp.profile.BuiltinProfiles.of(ec.getSystemType()) != null;
            if (!hasAddress && !hasKnownType) {
                throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                        "endpoints." + entry.getKey() + " 至少需要 endpoint/url 或已知 systemType");
            }
        }
        // 数据库驱动必须指定底层驱动类名或数据库类型（四类驱动中仅数据库无全局默认）
        for (DriverConfig driver : drivers.values()) {
            if (driver == null || !driver.isEnabled()) {
                continue;
            }
            String type = driver.getConnectorType();
            if ("database-connector".equals(type)
                    && isBlank(driver.getDriverClass()) && isBlank(driver.getDatabaseType())
                    && isBlank(driver.getJdbcDriver())) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "数据库驱动 " + driver.getId() + " 必须指定 driverClass 或 databaseType");
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    public static class EndpointConfig {
        /** 主机地址；极简配置可省略，由内置档案按 systemType 补全。 */
        private String endpoint;
        private Integer port;
        /**
         * URL 形式的地址（如 https://github.com 或 jdbc:mysql://host:3306/db）。
         * 写 URL 时可省略 endpoint/port/systemType，由推断链自动解析。
         */
        private String url;
        /** 用户选择的驱动（逻辑 id 或 className@version）；极简配置不需要写。 */
        private String driver;
        /** 兼容旧字段：未显式指定 driver 时作为驱动引用。 */
        private String connector;
        /** 凭证：vault:// 引用、credentials 段的 key、或 ${ENV} 占位符。 */
        private String credential;
        private String credentialRef;
        private String systemType;
        private String homeUrl;
        /** 认证方式覆盖；不写则取内置档案/驱动的默认策略。 */
        private String authStrategy;
        /** 引用的公共驱动配置 id（driver-configs 段的 id）；底层实现可覆盖内置档案。 */
        private String driverConfig;

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public Integer getPort() {
            return port;
        }

        public void setPort(Integer port) {
            this.port = port;
        }

        public String getConnector() {
            return connector;
        }

        public void setConnector(String connector) {
            this.connector = connector;
        }

        /** 端点最终选择的驱动引用：driver 优先，缺省回落到 connector。 */
        public String driverRef() {
            return driver == null || driver.trim().isEmpty() ? connector : driver;
        }

        public String getDriver() {
            return driver;
        }

        public void setDriver(String driver) {
            this.driver = driver;
        }

        public String getCredentialRef() {
            return credentialRef;
        }

        public void setCredentialRef(String credentialRef) {
            this.credentialRef = credentialRef;
        }

        public String getSystemType() {
            return systemType;
        }

        public void setSystemType(String systemType) {
            this.systemType = systemType;
        }

        public String getHomeUrl() {
            return homeUrl;
        }

        public void setHomeUrl(String homeUrl) {
            this.homeUrl = homeUrl;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getCredential() {
            return credential;
        }

        public void setCredential(String credential) {
            this.credential = credential;
            // 凭证只在一处声明：credential 同步到 credentialRef，避免重复配置
            if (this.credentialRef == null && credential != null) {
                this.credentialRef = credential;
            }
        }

        public String getAuthStrategy() {
            return authStrategy;
        }

        public void setAuthStrategy(String authStrategy) {
            this.authStrategy = authStrategy;
        }

        public String getDriverConfig() {
            return driverConfig;
        }

        public void setDriverConfig(String driverConfig) {
            this.driverConfig = driverConfig;
        }

        /** 凭证引用：显式 credentialRef 优先，否则取 credential。 */
        public String credentialRef() {
            return credentialRef == null || credentialRef.trim().isEmpty() ? credential : credentialRef;
        }
    }

    public static class CredentialConfig {
        private String type = "PASSWORD";
        private String username;
        private String secret;

        /** 查询接口只回传布尔标记，绝不回显明文。 */
        public boolean hasSecret() {
            return secret != null && !secret.isEmpty() && !secret.startsWith("<");
        }

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }
    }

    public boolean isMock() {
        return mock;
    }

    public void setMock(boolean mock) {
        this.mock = mock;
    }

    public int getRequestTimeoutMs() {
        return requestTimeoutMs;
    }

    public void setRequestTimeoutMs(int requestTimeoutMs) {
        this.requestTimeoutMs = requestTimeoutMs;
    }

    public int getSessionTtlMinutes() {
        return sessionTtlMinutes;
    }

    public void setSessionTtlMinutes(int sessionTtlMinutes) {
        this.sessionTtlMinutes = sessionTtlMinutes;
    }

    public String getMcpServer() {
        return mcpServer;
    }

    public void setMcpServer(String mcpServer) {
        this.mcpServer = mcpServer;
    }

    public String getSigningSecret() {
        return signingSecret;
    }

    public void setSigningSecret(String signingSecret) {
        this.signingSecret = signingSecret;
    }

    public String getConfigPath() {
        return configPath;
    }

    public void setConfigPath(String configPath) {
        this.configPath = configPath;
    }

    /** 仅供配置加载阶段写入。 */
    public Map<String, EndpointConfig> endpointsForWrite() {
        return endpoints;
    }

    /** 仅供配置加载阶段写入。 */
    public Map<String, CredentialConfig> credentialsForWrite() {
        return credentials;
    }

    /** 仅供配置加载阶段写入：按 key 覆盖指纹规则。 */
    public Map<String, FingerprintRule> fingerprintsForWrite() {
        return fingerprints;
    }

    public java.util.Collection<FingerprintRule> getFingerprints() {
        return Collections.unmodifiableCollection(fingerprints.values());
    }

    /** 仅供配置加载阶段写入：驱动描述按 id 覆盖。 */
    public Map<String, DriverConfig> driversForWrite() {
        return drivers;
    }

    public Map<String, DriverConfig> getDrivers() {
        return Collections.unmodifiableMap(drivers);
    }

    /** 仅供配置加载阶段写入：公共驱动配置按 id 定义一次。 */
    public Map<String, DriverConfig> driverConfigsForWrite() {
        return driverConfigs;
    }

    public Map<String, DriverConfig> getDriverConfigs() {
        return Collections.unmodifiableMap(driverConfigs);
    }

    /** 仅供配置加载阶段写入：大类驱动按 id/class 匹配，无版本。 */
    public Map<String, FamilyDriverConfig> familyDriversForWrite() {
        return familyDrivers;
    }

    public Map<String, FamilyDriverConfig> getFamilyDrivers() {
        return Collections.unmodifiableMap(familyDrivers);
    }

    /** 仅供配置加载阶段写入：授权策略按 id 覆盖。 */
    public Map<String, AuthStrategyConfig> authStrategiesForWrite() {
        return authStrategies;
    }

    public Map<String, AuthStrategyConfig> getAuthStrategies() {
        return Collections.unmodifiableMap(authStrategies);
    }

    /**
     * 驱动描述：一切皆是驱动。内置兜底 + 类路径/下载/数据库三种外部来源。
     * source 取值：builtin | classpath | download | database
     */
    public static class DriverConfig {
        private String id;
        private String className;
        private String version = "1.0.0";
        /**
         * 底层驱动类名（Class.forName 加载）：如 com.mysql.cj.jdbc.Driver / com.jcraft.jsch.JSch。
         * 没写则按 databaseType 映射，再没写取驱动实现类的默认；数据库必须指定类名或 databaseType。
         */
        private String driverClass;
        /** 数据库类型（mysql/oracle/postgresql/sqlserver），映射默认 JDBC 驱动类名与 URL 模板。 */
        private String databaseType;
        /** 该驱动关联的统一连接器类型 id；不填则取 MucpDriver.connectorType()。 */
        private String connectorType;
        private String source = "builtin";
        private String location;
        private String sha256;
        private String signature;
        private List<String> systemTypes = new ArrayList<String>();
        private List<String> protocols = new ArrayList<String>();
        private int priority = 0;
        private boolean enabled = true;
        private String authStrategy;
        /** database 来源使用的查询 SQL：需返回 id/class_name/version 等列。 */
        private String query;
        /** database 来源的 JDBC 驱动类；留空则由 JDBC 4 ServiceLoader 自动注册。 */
        private String jdbcDriver;
        /** database 来源的 JDBC 用户名；为空时不传凭证，由 JDBC URL 自行携带。 */
        private String username;
        /** database 来源的 JDBC 密码；日志不会输出。 */
        private String password;
        /** 驱动自定义选项（jdbcDriver / jdbcUrlTemplate / ssh.user 等），透传给数据面。 */
        private Map<String, String> options = new LinkedHashMap<String, String>();

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getClassName() {
            return className;
        }

        public void setClassName(String className) {
            this.className = className;
        }

        public String getVersion() {
            return version;
        }

        public void setVersion(String version) {
            this.version = version;
        }

        public String getDriverClass() {
            return driverClass;
        }

        public void setDriverClass(String driverClass) {
            this.driverClass = driverClass;
        }

        public String getDatabaseType() {
            return databaseType;
        }

        public void setDatabaseType(String databaseType) {
            this.databaseType = databaseType;
        }

        public String getConnectorType() {
            return connectorType;
        }

        public void setConnectorType(String connectorType) {
            this.connectorType = connectorType;
        }

        public String getSource() {
            return source;
        }

        public void setSource(String source) {
            this.source = source;
        }

        public String getLocation() {
            return location;
        }

        public void setLocation(String location) {
            this.location = location;
        }

        public String getSha256() {
            return sha256;
        }

        public void setSha256(String sha256) {
            this.sha256 = sha256;
        }

        public String getSignature() {
            return signature;
        }

        public void setSignature(String signature) {
            this.signature = signature;
        }

        public List<String> getSystemTypes() {
            return systemTypes;
        }

        public void setSystemTypes(List<String> systemTypes) {
            this.systemTypes = systemTypes;
        }

        public List<String> getProtocols() {
            return protocols;
        }

        public void setProtocols(List<String> protocols) {
            this.protocols = protocols;
        }

        public int getPriority() {
            return priority;
        }

        public void setPriority(int priority) {
            this.priority = priority;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getAuthStrategy() {
            return authStrategy;
        }

        public void setAuthStrategy(String authStrategy) {
            this.authStrategy = authStrategy;
        }

        public String getQuery() {
            return query;
        }

        public void setQuery(String query) {
            this.query = query;
        }

        public String getJdbcDriver() {
            return jdbcDriver;
        }

        public void setJdbcDriver(String jdbcDriver) {
            this.jdbcDriver = jdbcDriver;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public Map<String, String> getOptions() {
            return options;
        }

        public void setOptions(Map<String, String> options) {
            this.options = options == null ? new LinkedHashMap<String, String>() : options;
        }
    }

    /**
     * 大类驱动：定义"取连接的行为"，靠 id 或 class 匹配，没有版本概念。
     * 未配置时由四大内建驱动（BuiltinWeb/Database/Ssh/MailDriver）兜底。
     * 大类驱动加载的是小类驱动类（className），再完成连接与授权。
     */
    public static class FamilyDriverConfig {
        /** 大类 id：web / database / ssh / mail，对应 <family>-connector。 */
        private String id;
        /** 驱动实现类类名；留空用内建兜底类。 */
        private String className;
        private String connectorType;
        private String authStrategy;
        private int priority = 0;
        private boolean enabled = true;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getClassName() { return className; }
        public void setClassName(String className) { this.className = className; }
        public String getConnectorType() { return connectorType; }
        public void setConnectorType(String connectorType) { this.connectorType = connectorType; }
        public String getAuthStrategy() { return authStrategy; }
        public void setAuthStrategy(String authStrategy) { this.authStrategy = authStrategy; }
        public int getPriority() { return priority; }
        public void setPriority(int priority) { this.priority = priority; }
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    /** 授权策略描述：className 缺省时使用内置兜底策略。 */
    public static class AuthStrategyConfig {
        private String id;
        private String className;
        private String description;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getClassName() {
            return className;
        }

        public void setClassName(String className) {
            this.className = className;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }
    }

    public Map<String, EndpointConfig> getEndpoints() {
        return Collections.unmodifiableMap(endpoints);
    }

    public void setEndpoints(Map<String, EndpointConfig> endpoints) {
        this.endpoints = endpoints == null ? new LinkedHashMap<String, EndpointConfig>() : endpoints;
    }

    public Map<String, CredentialConfig> getCredentials() {
        return Collections.unmodifiableMap(credentials);
    }

    public void setCredentials(Map<String, CredentialConfig> credentials) {
        this.credentials = credentials == null ? new LinkedHashMap<String, CredentialConfig>() : credentials;
    }
}
