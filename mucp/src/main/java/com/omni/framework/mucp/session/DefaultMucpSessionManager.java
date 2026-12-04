package com.omni.framework.mucp.session;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.connector.support.DefaultConnection;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.util.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 默认会话管理器：会话与活连接一张表，TTL 到期即回收。 */
public class DefaultMucpSessionManager implements MucpSessionManager {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultMucpSessionManager.class);

    private final MucpConfig config;
    private final Map<String, MucpSession> sessions = new ConcurrentHashMap<String, MucpSession>();
    private final Map<String, MucpConnection> connections = new ConcurrentHashMap<String, MucpConnection>();

    public DefaultMucpSessionManager(MucpConfig config) {
        this.config = config;
    }

    @Override
    public MucpSession open(MucpConnection connection) throws MucpException {
        if (connection == null) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED, "不能为空的连接创建会话");
        }
        String id = Ids.sessionId();
        MucpSession session = new MucpSession();
        session.setSessionId(id);
        session.setSystemType(connection.systemType());
        session.setConnector(connection.connectorType());
        session.setEndpoint(String.valueOf(connection.endpoint()));
        session.setCredentialRef(connection.url().getCredential());
        session.setCreatedAt(Ids.nowIso());
        session.setExpiresAt(Instant.now()
                .plusSeconds(config.runtime().getSessionTtlMinutes() * 60L).toString());
        session.setCapabilitiesEndpoint("mucp://session/" + id + "/capabilities");
        session.setConnectionRef(connection.id());
        AuthState auth = connection.authState() == null ? AuthState.none() : connection.authState();
        session.setAuthScheme(auth.scheme().code());
        session.setAuthTokenRef(auth.tokenRef());
        session.setState(MucpSession.State.ACTIVE);

        sessions.put(id, session);
        connections.put(id, connection);
        session.setConnection(connection);
        if (connection instanceof DefaultConnection) {
            ((DefaultConnection) connection).attachSession(session);
        }
        LOG.info("session opened sessionId={} systemType={} connector={} expiresAt={}",
                id, session.getSystemType(), session.getConnector(), session.getExpiresAt());
        return session;
    }

    @Override
    public MucpSession get(String sessionId) throws MucpException {
        MucpSession session = sessions.get(sessionId);
        if (session == null) {
            throw MucpException.of(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "会话不存在或已回收: " + sessionId, null);
        }
        if (session.isExpired()) {
            close(sessionId);
            throw MucpException.of(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "会话已过期: " + sessionId, null);
        }
        return session;
    }

    @Override
    public MucpConnection connection(String sessionId) throws MucpException {
        get(sessionId);
        MucpConnection connection = connections.get(sessionId);
        if (connection == null) {
            throw MucpException.of(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "会话未绑定活连接: " + sessionId, sessionId);
        }
        return connection;
    }

    @Override
    public CapabilityInvocation invoke(String sessionId, String capability,
                                       Map<String, String> params) throws MucpException {
        MucpConnection connection = connection(sessionId);
        return connection.statement().invoke(capability, params);
    }

    @Override
    public void close(String sessionId) {
        MucpConnection connection = connections.remove(sessionId);
        MucpSession session = sessions.remove(sessionId);
        if (session != null) {
            session.setState(MucpSession.State.CLOSED);
        }
        if (connection != null) {
            connection.close();
        }
        LOG.info("session closed sessionId={}", sessionId);
    }

    @Override
    public void closeAll() {
        for (String id : new ArrayList<String>(connections.keySet())) {
            close(id);
        }
        for (String id : new ArrayList<String>(sessions.keySet())) {
            close(id);
        }
    }

    @Override
    public int activeCount() {
        return sessions.size();
    }

    @Override
    public Collection<String> sessionIds() {
        return Collections.unmodifiableCollection(new ArrayList<String>(sessions.keySet()));
    }
}
