package com.omni.framework.mucp;

import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 集中运行时配置：目录（连接器/型号/驱动/规则）+ 上层端点 + 凭证 + 运行时参数。
 *
 * <p>启动时一次性校验并解析所有端点，失败即快速失败。端点解析结果带来源标记，
 * 下游 connect 只读取"生效值"，不再关心用户到底写了几层。</p>
 */
public class RuntimeConfig {

    private boolean mock = true;
    private int requestTimeoutMs = 5000;
    private int sessionTtlMinutes = 30;
    private String mcpServer = "mcp://mucp/local";
    private String signingSecret = "mucp-dev-signing-secret-change-me";
    private String configPath;

    private MucpCatalog catalog = new MucpCatalog();
    private Map<String, EndpointConfig> endpoints = new LinkedHashMap<String, EndpointConfig>();
    private Map<String, CredentialConfig> credentials = new LinkedHashMap<String, CredentialConfig>();
    private Map<String, AuthStrategyConfig> authStrategies = new LinkedHashMap<String, AuthStrategyConfig>();
    private Map<String, ResolvedEndpoint> resolved = new LinkedHashMap<String, ResolvedEndpoint>();

    /** 启动校验：运行时参数 + 目录（驱动绑定、唯一性、默认驱动）。 */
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

    public MucpCatalog getCatalog() {
        return catalog;
    }

    public void setCatalog(MucpCatalog catalog) {
        this.catalog = catalog == null ? new MucpCatalog() : catalog;
    }

    public Map<String, ResolvedEndpoint> getResolved() {
        return Collections.unmodifiableMap(resolved);
    }

    public ResolvedEndpoint resolved(String key) {
        return key == null ? null : resolved.get(key);
    }

    /** 仅供解析阶段写入。 */
    public Map<String, ResolvedEndpoint> resolvedForWrite() {
        return resolved;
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

    public Map<String, EndpointConfig> getEndpoints() {
        return Collections.unmodifiableMap(endpoints);
    }

    public Map<String, EndpointConfig> endpointsForWrite() {
        return endpoints;
    }

    public void setEndpoints(Map<String, EndpointConfig> endpoints) {
        this.endpoints = endpoints == null ? new LinkedHashMap<String, EndpointConfig>() : endpoints;
    }

    public Map<String, CredentialConfig> getCredentials() {
        return Collections.unmodifiableMap(credentials);
    }

    public Map<String, CredentialConfig> credentialsForWrite() {
        return credentials;
    }

    public void setCredentials(Map<String, CredentialConfig> credentials) {
        this.credentials = credentials == null ? new LinkedHashMap<String, CredentialConfig>() : credentials;
    }

    public Map<String, AuthStrategyConfig> getAuthStrategies() {
        return Collections.unmodifiableMap(authStrategies);
    }

    /** 上层端点声明：所有字段都可省略，缺的由指纹与目录补。 */
    public static class EndpointConfig {
        /** 大类：连接器 id。 */
        private String connector;
        /** 小类：型号 key。 */
        private String system;
        /** 版本，用于匹配版本段。 */
        private String version;
        /** 主机地址；也可用 endpoint 字段。 */
        private String endpoint;
        private Integer port;
        /** URL 形式地址，可从中拆出 host/port/protocol。 */
        private String url;
        private String protocol;
        /** 授权类型，覆盖型号默认。 */
        private String auth;
        /** 指定 MUCP 驱动（id 或类名），必须属于该连接器。 */
        private String mucpDriver;
        private String credential;
        private String credentialRef;
        private String homeUrl;
        /** 邮件发信端点。 */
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

        /** 凭证引用：显式 credentialRef 优先，否则取 credential。 */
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

        /** 查询接口只回传布尔标记，绝不回显明文。 */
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
