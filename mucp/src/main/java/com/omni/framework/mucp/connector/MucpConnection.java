package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.auth.AuthContext;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * MUCP 活连接：本框架唯一的连接抽象，等价 JDBC 的 {@code Connection}。
 *
 * <p>{@code MucpDriverManager.getConnection(url, credential)} 直接返回它。连接对象没有"先建、后授权"
 * 两个阶段：授权方案是建连的输入（URL 上的 auth 策略或驱动声明），构造完成即为完整连接，
 * 因此本接口只有读取授权态的方法，没有任何写入授权态的方法。</p>
 *
 * <p><b>本接口不做能力调用。</b>与 JDBC 一致：{@code Connection} 只管连接与关闭、持有原生句柄，
 * 发请求由 {@link #statement()} 返回的能力语句执行——</p>
 *
 * <pre>
 * MucpConnection connection = ...;
 * CapabilityStatement statement = connection.statement();   // 等价 conn.createStatement()
 * statement.invoke("query", params);                         // 等价 statement.executeQuery(sql)
 * statement.close();                                         // 只关语句，连接仍可用
 * </pre>
 *
 * <p>这样换能力实现不牵动连接生命周期，换连接实现也不牵动协议细节。</p>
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

    /**
     * 授权上下文：授权态 + 携带方式 + 授权模式，建连完成时即确定；没有认证时返回
     * {@link AuthContext#none()}，永远不为 {@code null}。
     *
     * <p>连接只交出这一个对象，不再摊平出 {@code authScheme / authTokenRef / authExpiresAt}——
     * 那些字段从 {@link AuthContext#state()} 上取。续期由句柄完成，连接读到的是最新态。</p>
     */
    AuthContext auth();

    /** 授权态快捷方式，等价 {@code auth().state()}。 */
    default AuthState authState() {
        return auth().state();
    }

    /**
     * 托管会话 id；未由 {@code MucpSessionManager} 托管时为 {@code null}。
     *
     * <p>连接只存 id，不持有会话对象：审计回填需要的只是这个字符串，
     * 会话到连接是单向引用，对象图保持 DAG。</p>
     */
    String sessionId();

    /**
     * 原生句柄（JDBC Connection / JSch Session / Store / WebSession 等）。
     *
     * <p>能力对象靠它发真实请求；连接自身不解释这个句柄。</p>
     */
    Object nativeHandle();

    /**
     * 新建一条能力语句，绑定本连接（等价 JDBC 的 {@code createStatement()}）。
     *
     * <p>语句持有连接，能力名、能力执行都在它身上；连接只负责把它交出去。
     * 每次调用都返回新语句，关闭互不影响。</p>
     */
    CapabilityStatement statement();

    boolean isOpen();

    /** 幂等关闭：释放原生句柄（会话回收由 MucpSessionManager 负责）。 */
    void close();
}
