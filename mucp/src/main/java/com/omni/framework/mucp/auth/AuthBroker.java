package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 授权策略执行器：按 URL 上的 {@code auth} 选策略并执行。
 *
 * <p>它不是链路中的一步，也在建连之前：只负责把授权方案补全到 URL 上，
 * 不接收也不产生连接、不存在授权结果对象。URL 未指定策略时原样返回，
 * 由驱动声明的方案兜底；指定了策略却找不到实现时直接报错，不允许静默降级。</p>
 */
public interface AuthBroker {

    /** 按引用取凭证；mock 模式下允许空凭证并补齐占位值。 */
    Credential credential(String credentialRef) throws MucpException;

    /**
     * 执行 URL 指定的授权策略，返回补充了授权信息的 URL。
     *
     * @return 带 authScheme / authTokenRef / authExpiresAt 的 URL；未指定策略时返回原 URL
     */
    MucpUrl authorize(MucpUrl url, Credential credential) throws MucpException;
}
