package com.omni.framework.mucp.session;

import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.MucpSession;

import java.util.Collection;

/**
 * MUCP 会话管理器：会话的注册表与生命周期，只此两件事。
 *
 * <p>执行能力不在这里——{@link MucpSession#invoke} 自己完成，管理器不必也不该
 * 再提供一条 {@code invoke(sessionId, ...)} 的并行通道（两条路做同一件事，迟早一边漏改）。</p>
 *
 * <p>关闭也留在这里：TTL 回收、{@code closeAll} 都需要注册表，而会话不持有注册表。
 * 上层写 {@code manager.close(session.getSessionId())}。</p>
 */
public interface MucpSessionManager {

    /** 为已授权连接创建会话并托管（1:1）。 */
    MucpSession open(MucpConnection connection) throws MucpException;

    /** 取会话（不存在或过期抛异常），拿到即可执行能力。 */
    MucpSession get(String sessionId) throws MucpException;

    /** 幂等关闭会话与活连接。 */
    void close(String sessionId);

    void closeAll();

    int activeCount();

    Collection<String> sessionIds();
}
