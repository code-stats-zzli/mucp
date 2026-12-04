package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;

import java.util.List;
import java.util.Map;

/**
 * 能力语句：绑定一条连接的能力执行对象，等价 JDBC 的 {@code Statement}。
 *
 * <p>它<b>持有</b>连接，调用时不用再传——{@code statement.invoke("query", params)}
 * 对应 {@code statement.executeQuery(sql)}。连接只管连接与关闭（
 * {@link MucpConnection}），发请求在这里。</p>
 *
 * <p>生命周期独立于连接：{@link #close()} 只释放语句自身，连接仍可继续使用，
 * 也可以再开新语句。连接关闭后，已开语句的调用会被拒绝。</p>
 */
public interface CapabilityStatement extends AutoCloseable {

    /** 语句绑定的连接。 */
    MucpConnection connection();

    /** 语句背后的能力对象（域能力契约，共享单例）。 */
    Connector connector();

    /** 该连接可用的能力名。 */
    List<String> capabilities();

    /** 用已授权连接执行一次能力。 */
    CapabilityInvocation invoke(String capability, Map<String, String> params) throws MucpException;

    /** 无参数能力。 */
    CapabilityInvocation invoke(String capability) throws MucpException;

    /** 语句是否已关闭（与连接是否关闭无关）。 */
    boolean isClosed();

    /** 幂等关闭：只关语句，不关连接。 */
    @Override
    void close();
}
