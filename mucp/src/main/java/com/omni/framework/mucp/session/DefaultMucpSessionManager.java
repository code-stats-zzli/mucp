package com.omni.framework.mucp.session;

import com.omni.framework.mucp.McpConfig;
import com.omni.framework.mucp.connection.MucpConnection;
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

    private final McpConfig mcp;
    private final Map<String, MucpConnection> connections = new ConcurrentHashMap<String, MucpConnection>();

    public DefaultMucpSessionManager(McpConfig mcp) {
        this.mcp = mcp;
    }

    @Override
    public void register(MucpSession session, MucpConnection connection) {
        if (session == null) {
            return;
        }
        if (connection != null) {
            connections.put(session.getSessionId(), connection);
        }
        LOG.info("session registered sessionId={} active={}", session.getSessionId(), activeCount());
    }

    @Override
    public MucpSession get(String sessionId) throws MucpException {
        return mcp.sessionManager().get(sessionId);
    }

    @Override
    public MucpConnection connection(String sessionId) throws MucpException {
        MucpSession session = get(sessionId);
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
        return connection(sessionId).invoke(capability, params);
    }

    @Override
    public void close(String sessionId) {
        MucpConnection connection = connections.remove(sessionId);
        if (connection != null) {
            connection.close();
        } else {
            mcp.sessionManager().close(sessionId);
        }
    }

    @Override
    public void closeAll() {
        for (String id : new ArrayList<String>(connections.keySet())) {
            close(id);
        }
    }

    @Override
    public int activeCount() {
        return mcp.sessionManager().activeCount();
    }

    @Override
    public Collection<String> sessionIds() {
        return Collections.unmodifiableCollection(new ArrayList<String>(connections.keySet()));
    }
}
