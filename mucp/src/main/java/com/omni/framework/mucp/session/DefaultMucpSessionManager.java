package com.omni.framework.mucp.session;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 默认会话管理器：委托底层 SessionManager 判定有效期，自己维护会话↔活连接映射。 */
public class DefaultMucpSessionManager implements MucpSessionManager {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultMucpSessionManager.class);

    private final MucpConfig config;
    private final Map<String, MucpConnector> connectors = new ConcurrentHashMap<String, MucpConnector>();

    public DefaultMucpSessionManager(MucpConfig config) {
        this.config = config;
    }

    @Override
    public void register(MucpSession session, MucpConnector connector) {
        if (session == null) {
            return;
        }
        if (connector != null) {
            connectors.put(session.getSessionId(), connector);
            session.setConnection(connector);
        }
        LOG.info("session registered sessionId={} active={}", session.getSessionId(), activeCount());
    }

    @Override
    public MucpSession get(String sessionId) throws MucpException {
        return config.sessionManager().get(sessionId);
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
        if (connector != null) {
            connector.close();
        } else {
            config.sessionManager().close(sessionId);
        }
    }

    @Override
    public void closeAll() {
        for (String id : new ArrayList<String>(connectors.keySet())) {
            close(id);
        }
    }

    @Override
    public int activeCount() {
        return config.sessionManager().activeCount();
    }

    @Override
    public Collection<String> sessionIds() {
        return Collections.unmodifiableCollection(new ArrayList<String>(connectors.keySet()));
    }
}
