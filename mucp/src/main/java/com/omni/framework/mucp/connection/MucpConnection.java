package com.omni.framework.mucp.connection;

import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;

import java.util.Map;

/**
 * MUCP 活连接：JDBC Connection 的对应物。
 *
 * <p>由六步模板产出，底层持有真实连接句柄，同时绑定连接器（能力）与会话（认证态）。
 * 上层拿到它就能直接执行能力，不再传 sessionId、不再关心六步骤。</p>
 */
public interface MucpConnection {

    /** 绑定的会话（认证态：token / cookie 由 SessionManager 托管）。 */
    MucpSession session();

    /** 该连接归属的连接器（能力层）。 */
    MucpConnector connector();

    /** 系统类型 / 连接器类型。 */
    String systemType();

    String connectorType();

    /** 用已认证连接执行一次能力。 */
    CapabilityInvocation invoke(String capability, Map<String, String> params) throws MucpException;

    /** 无参数能力。 */
    CapabilityInvocation invoke(String capability) throws MucpException;

    /** 底层原生句柄（JDBC Connection / JSch Session / CookieManager 等）。 */
    Object nativeHandle();

    boolean isOpen();

    /** 幂等关闭：释放底层句柄并回收会话。 */
    void close();
}
