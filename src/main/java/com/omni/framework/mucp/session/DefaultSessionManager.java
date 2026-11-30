package com.omni.framework.mucp.session;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.util.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 内存会话管理器：sessionId 不可预测、带 TTL、过期即回收。 */
public class DefaultSessionManager implements SessionManager {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultSessionManager.class);

    private final RuntimeConfig config;
    private final Map<String, MucpSession> sessions = new ConcurrentHashMap<String, MucpSession>();

    public DefaultSessionManager(RuntimeConfig config) {
        this.config = config;
    }

    @Override
    public MucpSession create(SystemDescriptor descriptor, AuthResult authResult, Endpoint endpoint,
                              String credentialRef, String connectionRef) throws MucpException {
        String id = Ids.sessionId();
        MucpSession session = new MucpSession();
        session.setSessionId(id);
        session.setSystemType(descriptor.getSystemType());
        session.setConnector(descriptor.getConnector());
        session.setEndpoint(endpoint.toString());
        session.setCredentialRef(credentialRef);
        session.setCreatedAt(Ids.nowIso());
        session.setExpiresAt(Instant.now().plusSeconds(config.getSessionTtlMinutes() * 60L).toString());
        session.setCapabilitiesEndpoint("mucp://session/" + id + "/capabilities");
        session.setConnectionRef(connectionRef);
        session.setAuthTokenRef(authResult.getTokenRef());
        session.setState(MucpSession.State.ACTIVE);
        sessions.put(id, session);
        LOG.info("session created sessionId={} systemType={} expiresAt={}",
                id, session.getSystemType(), session.getExpiresAt());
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
            session.setState(MucpSession.State.EXPIRED);
            sessions.remove(sessionId);
            throw MucpException.of(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "会话已过期: " + sessionId, null);
        }
        return session;
    }

    @Override
    public void close(String sessionId) {
        MucpSession session = sessions.get(sessionId);
        if (session != null) {
            session.setState(MucpSession.State.CLOSED);
            sessions.remove(sessionId);
            LOG.info("session closed sessionId={}", sessionId);
        }
    }

    @Override
    public int activeCount() {
        return sessions.size();
    }
}
