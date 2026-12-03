package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 授权策略执行器：按 URL 上的 {@code auth} 选策略并执行。
 *
 * <p>它不是链路中的一步，只在驱动 {@code getConnection} 内部被调用；不返回任何结果对象，
 * 授权态直接写入传入的连接。返回 {@code false} 表示 URL 未指定策略，由驱动原生授权兜底；
 * URL 指定了策略却找不到实现时直接报错，不允许静默降级。</p>
 */
public interface AuthBroker {

    /** 按引用取凭证；mock 模式下允许空凭证并补齐占位值。 */
    Credential credential(String credentialRef) throws MucpException;

    /**
     * 执行 URL 指定的授权策略，把授权态写入连接。
     *
     * @return {@code true} 表示策略已执行并写入授权态；{@code false} 表示未指定策略，由驱动兜底
     */
    boolean authorize(MucpConnector connection, Credential credential, MucpUrl url) throws MucpException;
}
