package com.omni.framework.mucp.message;

import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 已认证会话：上层拿到的操作门面。
 *
 * <p>会话持有活连接，因此"拿到会话就能办事"——{@link #invoke} 直接执行能力，
 * 不需要再回会话管理器取连接。要更细的语句级控制时用 {@link #connection()} 自己开语句。</p>
 *
 * <p>生命周期归 {@code MucpSessionManager}：它负责注册、TTL 回收与 <b>close</b>。
 * 会话不持有注册表，所以不提供 {@code close()}——否则要么留脏条目，要么反向依赖管理器。</p>
 */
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
    /** 认证方案（form-cookie / token-header / basic ...），来自连接的授权态。 */
    private String authScheme;
    /** 会话绑定的活连接：仅内存持有，上层拿到会话即可执行能力。 */
    private transient MucpConnection connection;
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

    /** 会话绑定的活连接；由 MucpSessionManager 在托管会话时挂载。 */
    public MucpConnection connection() {
        return connection;
    }

    public void setConnection(MucpConnection connection) {
        this.connection = connection;
    }

    /**
     * 用本会话执行一次能力：等价 {@code connection().statement().invoke(...)}。
     *
     * <p>会话语义上只有一个前提——它被托管着且未关闭。具体能力是否合法由连接器判断，
     * 会话不做第二套校验。</p>
     */
    public CapabilityInvocation invoke(String capability, Map<String, String> params)
            throws MucpException {
        if (state == State.CLOSED) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED, "会话已关闭: " + sessionId);
        }
        if (connection == null) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED, "会话未绑定活连接: " + sessionId);
        }
        return connection.statement().invoke(capability, params);
    }

    public CapabilityInvocation invoke(String capability) throws MucpException {
        return invoke(capability, Collections.<String, String>emptyMap());
    }

    /** 本会话可用的能力名；未绑定连接时为空列表。 */
    public List<String> capabilities() {
        return connection == null
                ? Collections.<String>emptyList() : connection.statement().capabilities();
    }

    public State getState() {
        return state;
    }

    public void setState(State state) {
        this.state = state;
    }
}
