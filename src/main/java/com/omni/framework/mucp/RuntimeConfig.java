package com.omni.framework.mucp;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

import java.util.Collections;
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
            if (ec == null || ec.getEndpoint() == null || ec.getPort() == null || ec.getConnector() == null) {
                throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                        "endpoints." + entry.getKey() + " 缺少 endpoint/port/connector");
            }
        }
    }

    public static class EndpointConfig {
        private String endpoint;
        private Integer port;
        private String connector;
        private String credentialRef;
        private String systemType;
        private String homeUrl;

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
