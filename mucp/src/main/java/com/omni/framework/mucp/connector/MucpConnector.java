package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;

import java.util.List;
import java.util.Map;

/**
 * MUCP 活连接：JDBC Connection 的对应物，也是 {@code Mucp.getConnection()} 的返回类型。
 *
 * <p>由六步模板产出，底层持有真实连接句柄，绑定能力层（{@link ConnectorSpi}）与会话认证态。
 * 上层拿到它就能直接执行能力，不再传 sessionId、不再关心六步骤。</p>
 */
public interface MucpConnector {

    /** 绑定的会话（认证态：token / cookie 由会话管理器托管）。 */
    MucpSession session();

    /** 该连接归属的能力类型（web / database / ssh / mail）。 */
    String id();

    /** 系统类型 / 连接器类型。 */
    String systemType();

    String connectorType();

    /** 该连接可用的能力名。 */
    List<String> capabilities();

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
