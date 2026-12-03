package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.List;
import java.util.Map;

/**
 * MUCP 活连接：本框架唯一的连接抽象，等价 JDBC 的 {@code Connection}。
 *
 * <p>{@code MucpDriverManager.getConnection(url, credential)} 直接返回它，拿到即建连与授权都已完成——
 * 不存在独立的"原生连接"抽象层，也没有单独的授权步骤；原生句柄通过 {@link #nativeHandle()}
 * 交给连接器内部使用。</p>
 */
public interface MucpConnector {

    /** 连接 id（进程内唯一）。 */
    String id();

    /** 建连时的 URL（已含解析与探测补全的信息）。 */
    MucpUrl url();

    Endpoint endpoint();

    String systemType();

    String connectorType();

    /** 授权结果；连接可用的前提是授权已经成功。 */
    AuthResult auth();

    /** 绑定的会话；由 {@code MucpSessionManager} 在注册时挂载。 */
    MucpSession session();

    /** 原生句柄（JDBC Connection / JSch Session / Store / CookieManager 等）。 */
    Object nativeHandle();

    /** 该连接可用的能力名。 */
    List<String> capabilities();

    /** 用已授权连接执行一次能力。 */
    CapabilityInvocation invoke(String capability, Map<String, String> params) throws MucpException;

    /** 无参数能力。 */
    CapabilityInvocation invoke(String capability) throws MucpException;

    boolean isOpen();

    /** 幂等关闭：释放原生句柄（会话回收由 MucpSessionManager 负责）。 */
    void close();
}
