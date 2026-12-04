package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.List;
import java.util.Map;

/**
 * MUCP 活连接：本框架唯一的连接抽象，等价 JDBC 的 {@code Connection}。
 *
 * <p>{@code MucpDriverManager.getConnection(url, credential)} 直接返回它。连接对象没有"先建、后授权"
 * 两个阶段：授权方案是建连的输入（URL 上的 auth 策略或驱动声明），构造完成即为完整连接，
 * 因此本接口只有读取授权态的方法，没有任何写入授权态的方法。</p>
 */
public interface MucpConnection {

    /** 连接 id（进程内唯一）。 */
    String id();

    /** 建连时的 URL（已含解析、探测与授权补全的信息）。 */
    MucpUrl url();

    Endpoint endpoint();

    String systemType();

    String connectorType();

    /**
     * 探测结论快照：系统、协议、置信度。
     *
     * <p>结论对象只在编排层完整存在；连接上可读的是 URL 上的三个只读标签
     * （probeId / confidence / protocol），用于展示与排障，不参与任何判定。</p>
     */
    ProbeVerdict system();

    /** 授权方案（form-cookie / token-header / password ...）。 */
    String authScheme();

    /** 授权对象（token / cookie 原文），仅内存使用；建连即认证时为 null。 */
    LoginInfo authInfo();

    /** 建连时用的授权策略；连接器调用能力时按它把授权对象填进真实请求。 */
    AuthStrategy authStrategy();

    /** 授权凭据引用（tokenref:// / sessionref://）；不是凭据原文。 */
    String authTokenRef();

    /** 授权过期时间（ISO-8601），可为 null 表示不失效。 */
    String authExpiresAt();

    /** 是否已授权；构造完成时必然为 true。 */
    boolean isAuthorized();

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
