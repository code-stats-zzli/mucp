package com.omni.framework.mucp.message;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/** 已认证会话：由 Runtime 托管，capabilitiesEndpoint MUST 绑定到该会话。 */
public class MucpSession {

    public enum State {
        ACTIVE, EXPIRED, CLOSED
    }

    private String sessionId;
    private String systemType;
    private String connector;
    private String endpoint;
    private String credentialRef;
    private String createdAt;
    private String expiresAt;
    private String capabilitiesEndpoint;
    private String connectionRef;
    private String authTokenRef;
    /** 认证方案（form-cookie / token-header / basic ...），来自 AuthResult。 */
    private String authScheme;
    /** 会话级授权态：仅内存持有，供数据面连接器注入请求；不写入任何协议消息。 */
    private transient String authToken;
    private transient String cookie;
    /** 会话绑定的活连接：仅内存持有，上层拿到会话即可执行能力。 */
    private transient com.omni.framework.mucp.connector.MucpConnector connection;
    private State state = State.ACTIVE;

    public boolean isExpired() {
        if (state == State.EXPIRED || state == State.CLOSED) {
            return true;
        }
        if (expiresAt == null) {
            return false;
        }
        try {
            return !Instant.now().isBefore(Instant.parse(expiresAt));
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public String getSystemType() {
        return systemType;
    }

    public void setSystemType(String systemType) {
        this.systemType = systemType;
    }

    public String getConnector() {
        return connector;
    }

    public void setConnector(String connector) {
        this.connector = connector;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getCredentialRef() {
        return credentialRef;
    }

    public void setCredentialRef(String credentialRef) {
        this.credentialRef = credentialRef;
    }

    public String getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(String createdAt) {
        this.createdAt = createdAt;
    }

    public String getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(String expiresAt) {
        this.expiresAt = expiresAt;
    }

    public String getCapabilitiesEndpoint() {
        return capabilitiesEndpoint;
    }

    public void setCapabilitiesEndpoint(String capabilitiesEndpoint) {
        this.capabilitiesEndpoint = capabilitiesEndpoint;
    }

    public String getConnectionRef() {
        return connectionRef;
    }

    public void setConnectionRef(String connectionRef) {
        this.connectionRef = connectionRef;
    }

    public String getAuthTokenRef() {
        return authTokenRef;
    }

    public void setAuthTokenRef(String authTokenRef) {
        this.authTokenRef = authTokenRef;
    }

    public String getAuthScheme() {
        return authScheme;
    }

    public void setAuthScheme(String authScheme) {
        this.authScheme = authScheme;
    }

    public String getAuthToken() {
        return authToken;
    }

    public void setAuthToken(String authToken) {
        this.authToken = authToken;
    }

    public String getCookie() {
        return cookie;
    }

    public void setCookie(String cookie) {
        this.cookie = cookie;
    }

    /** 会话绑定的活连接；由 MucpConnectorBuilder 在 GET_CONNECTION 阶段挂载。 */
    public com.omni.framework.mucp.connector.MucpConnector getConnection() {
        return connection;
    }

    public void setConnection(com.omni.framework.mucp.connector.MucpConnector connection) {
        this.connection = connection;
    }

    public State getState() {
        return state;
    }

    public void setState(State state) {
        this.state = state;
    }
}
