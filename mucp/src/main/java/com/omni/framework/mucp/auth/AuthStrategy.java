package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 授权策略 SPI：回答且只回答一个问题——<b>授权态从哪来</b>。
 *
 * <ul>
 *   <li>{@link #id()}：唯一 id，URL 的 auth 段按它取策略；</li>
 *   <li>{@link #login}：用 URL + 凭证换一个 {@link AuthState}；</li>
 *   <li>{@link #renew}：有默认实现（再取一次），需要 refresh_token / 签名轮换时覆写。</li>
 * </ul>
 *
 * <p>实现负担就是一个方法。定制路径通常不用从零写：继承
 * {@code com.omni.framework.mucp.auth.support.FormLoginStrategy} 只覆写需要变的那一步；
 * 连登录请求都不需要（如 API Key）就实现本接口一个方法即可。</p>
 *
 * <p>策略不接收也不产生连接，也不写请求头——头由 {@link AuthCarrier} 决定；
 * 需要签名、多个头、query 参数时覆写 {@link #carrier()}，常规站点不用管。</p>
 *
 * <p>通过 {@code META-INF/services/com.omni.framework.mucp.auth.AuthStrategy} 或配置发现。</p>
 */
public interface AuthStrategy {

    /** 唯一 id，如 form-cookie / token-header / basic。 */
    String id();

    /**
     * 获取授权态。
     *
     * @return 授权态；{@link AuthState#none()} 表示该站点不需要登录（建连即认证）
     */
    AuthState login(MucpUrl url, Credential credential) throws MucpException;

    /**
     * 续期：授权过期或请求被拒（401/403）时重新获取。
     *
     * <p>默认就是再取一次；需要 refresh_token、签名轮换的站点覆写本方法。
     * 接口仍只有一个实现方法——续期用户不写也能工作。</p>
     */
    default AuthState renew(MucpUrl url, Credential credential, AuthState expired) throws MucpException {
        return login(url, credential);
    }

    /** 是否为高风险策略（明文密码、Basic 等），供审计标记。 */
    default boolean highRisk() {
        return false;
    }

    /**
     * 携带方式：值放哪里。
     *
     * <p>默认按方案查表（Cookie / Bearer / Basic / API Key），够用就不写。
     * 签名、多个头、query 参数这类约定覆写本方法返回自己的 {@link AuthCarrier}——
     * 连接器不会因此改动一行。</p>
     */
    default AuthCarrier carrier() {
        return AuthCarrier.byScheme();
    }
}
