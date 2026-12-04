package com.omni.framework.mucp.session;

import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;

import java.util.Collection;
import java.util.Map;

/**
 * MUCP 会话管理器：会话生命周期与活连接的唯一托管方。
 *
 * <p>会话与活连接 1:1 绑定：{@link #open} 创建会话并挂载连接，
 * {@link #close} 一并回收，不存在第二套 SessionManager。</p>
 */
public interface MucpSessionManager {

    /** 为已授权连接创建会话并托管（1:1）。 */
    MucpSession open(MucpConnection connection) throws MucpException;

    /** 取会话（不存在或过期抛异常）。 */
    MucpSession get(String sessionId) throws MucpException;

    /** 取会话绑定的活连接。 */
    MucpConnection connection(String sessionId) throws MucpException;

    /** 用会话执行能力：等价于 connection(sessionId).connector().invoke(connection, ...)。 */
    CapabilityInvocation invoke(String sessionId, String capability, Map<String, String> params)
            throws MucpException;

    /** 幂等关闭会话与活连接。 */
    void close(String sessionId);

    void closeAll();

    int activeCount();

    Collection<String> sessionIds();
}
