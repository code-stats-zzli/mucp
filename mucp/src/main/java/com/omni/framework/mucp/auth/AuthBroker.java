package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 授权策略执行器：按 URL 上的 {@code auth} 选策略并执行。
 *
 * <p>它不是链路中的一步，只在驱动 {@code getConnection} 内部被调用；返回 {@code null}
 * 表示 URL 未指定策略，由驱动原生授权兜底。URL 指定了策略却找不到实现时直接报错，
 * 不允许静默降级。</p>
 */
public interface AuthBroker {

    /** 按引用取凭证；mock 模式下允许空凭证并补齐占位值。 */
    Credential credential(String credentialRef) throws MucpException;

    /**
     * 执行 URL 指定的授权策略。
     *
     * @return 授权结果；{@code null} 表示未指定策略，调用方（驱动）自行兜底
     */
    AuthResult authorize(Object nativeHandle, Credential credential, MucpUrl url) throws MucpException;
}
