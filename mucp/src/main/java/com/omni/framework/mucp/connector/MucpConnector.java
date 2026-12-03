package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.error.MucpException;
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
 * 不存在独立的"原生连接"层，也不存在"授权结果"这类中间对象：授权方案、令牌引用与过期时间
 * 就是连接自身的字段。原生句柄通过 {@link #nativeHandle()} 交给连接器内部使用。</p>
 */
public interface MucpConnector {

    /** 连接 id（进程内唯一）。 */
    String id();

    /** 建连时的 URL（已含解析与探测补全的信息）。 */
    MucpUrl url();

    Endpoint endpoint();

    String systemType();

    String connectorType();

    /** 授权方案（form-cookie / token-header / password ...）；未授权时为 null。 */
    String authScheme();

    /** 授权凭据引用（tokenref:// / sessionref://）；不是凭据原文。 */
    String authTokenRef();

    /** 授权过期时间（ISO-8601），可为 null 表示不失效。 */
    String authExpiresAt();

    /** 是否已授权；连接被返回时必然为 true。 */
    boolean isAuthorized();

    /**
     * 写入授权态：由驱动在 {@code getConnection} 内、授权环节完成后调用。
     * 业务侧不需要也不应该调用——拿到连接就代表授权已经结束。
     */
    void authorized(String scheme, String tokenRef, String expiresAt);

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
