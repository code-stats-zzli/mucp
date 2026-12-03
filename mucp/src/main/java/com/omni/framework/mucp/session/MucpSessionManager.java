package com.omni.framework.mucp.session;

import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;

import java.util.Collection;
import java.util.Map;

/**
 * MUCP 会话管理器：统一托管所有会话与活连接。
 *
 * <p>构建器产出会话后注册进来，上层从这里按 sessionId 取会话、拿活连接执行能力。
 * 会话与活连接 1:1 绑定，关闭时一并回收，杜绝 sessionId 泄漏。</p>
 */
public interface MucpSessionManager {

    /** 注册会话与活连接（1:1）。 */
    void register(MucpSession session, MucpConnector connector);

    /** 取会话（不存在或过期抛异常）。 */
    MucpSession get(String sessionId) throws MucpException;

    /** 取会话绑定的活连接。 */
    MucpConnector connector(String sessionId) throws MucpException;

    /** 用会话执行能力：等价于 connector(sessionId).invoke(...)。 */
    CapabilityInvocation invoke(String sessionId, String capability, Map<String, String> params)
            throws MucpException;

    /** 幂等关闭会话与活连接。 */
    void close(String sessionId);

    void closeAll();

    int activeCount();

    Collection<String> sessionIds();
}
