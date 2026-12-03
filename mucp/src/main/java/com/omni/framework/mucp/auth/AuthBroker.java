package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 授权执行器：解决"这家站点怎么登录"的差异化问题。
 *
 * <p>它只做两件事：按 URL 上的 auth 唯一 id 取策略，取凭证并执行登录拿到授权对象
 * （token / cookie）。不接收也不产生连接——授权对象由驱动在建连时装进句柄，
 * 由连接器在调用时按策略 {@code fill} 填进真实请求。</p>
 *
 * <p>URL 未指定方案时用内置的常规网站方案（默认前置 + 默认后置）；
 * 指定了却找不到实现时直接报错，不允许静默降级。</p>
 */
public interface AuthBroker {

    /** 按引用取凭证；mock 模式下允许空凭证并补齐占位值。 */
    Credential credential(String credentialRef) throws MucpException;

    /** 按 URL 上的 auth 唯一 id 取策略；未指定时取内置常规网站方案。 */
    AuthStrategy strategy(MucpUrl url) throws MucpException;

    /**
     * 执行一次登录，拿到授权对象。
     *
     * @return 授权对象；{@link LoginInfo#none()} 表示该方案不需要登录（建连即认证）
     */
    LoginInfo login(MucpUrl url, Credential credential) throws MucpException;
}
