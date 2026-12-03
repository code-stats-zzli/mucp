package com.omni.framework.mucp.session;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.connector.support.DefaultMucpConnector;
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
    private final Map<String, MucpConnector> connectors = new ConcurrentHashMap<String, MucpConnector>();

    public DefaultMucpSessionManager(MucpConfig config) {
        this.config = config;
    }

    @Override
    public MucpSession open(MucpConnector connector) throws MucpException {
        if (connector == null) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED, "不能为空的连接创建会话");
        }
        String id = Ids.sessionId();
        MucpSession session = new MucpSession();
        session.setSessionId(id);
        session.setSystemType(connector.systemType());
        session.setConnector(connector.connectorType());
        session.setEndpoint(String.valueOf(connector.endpoint()));
        session.setCredentialRef(connector.url().getCredential());
        session.setCreatedAt(Ids.nowIso());
        session.setExpiresAt(Instant.now()
                .plusSeconds(config.getSessionTtlMinutes() * 60L).toString());
        session.setCapabilitiesEndpoint("mucp://session/" + id + "/capabilities");
        session.setConnectionRef(connector.id());
        if (connector.auth() != null) {
            session.setAuthScheme(connector.auth().getAuthScheme());
            session.setAuthTokenRef(connector.auth().getTokenRef());
        }
        session.setState(MucpSession.State.ACTIVE);

        sessions.put(id, session);
        connectors.put(id, connector);
        session.setConnection(connector);
        if (connector instanceof DefaultMucpConnector) {
            ((DefaultMucpConnector) connector).attachSession(session);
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
    public MucpConnector connector(String sessionId) throws MucpException {
        get(sessionId);
        MucpConnector connector = connectors.get(sessionId);
        if (connector == null) {
            throw MucpException.of(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "会话未绑定活连接: " + sessionId, sessionId);
        }
        return connector;
    }

    @Override
    public CapabilityInvocation invoke(String sessionId, String capability,
                                       Map<String, String> params) throws MucpException {
        return connector(sessionId).invoke(capability, params);
    }

    @Override
    public void close(String sessionId) {
        MucpConnector connector = connectors.remove(sessionId);
        MucpSession session = sessions.remove(sessionId);
        if (session != null) {
            session.setState(MucpSession.State.CLOSED);
        }
        if (connector != null) {
            connector.close();
        }
        LOG.info("session closed sessionId={}", sessionId);
    }

    @Override
    public void closeAll() {
        for (String id : new ArrayList<String>(connectors.keySet())) {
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
