package com.omni.framework.mucp.auth.strategy;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.Map;

/**
 * 授权策略 SPI：就是三个方法，用户想自定义哪一步就覆写哪一步。
 *
 * <ol>
 *   <li>{@link #id()}：唯一 id，URL 的 auth 段按它取策略；</li>
 *   <li>{@link #login}：拿授权对象——用 URL + 凭证组装真实登录请求、执行、解析出 token / cookie；</li>
 *   <li>{@link #fill}：调用时把授权对象填进真实请求（Cookie 头 / Authorization 头）。</li>
 * </ol>
 *
 * <p>第四个行为 {@link #renew} 有默认实现（再登录一次），不算实现负担，
 * 但补上了"过期后怎么办"这个授权闭环的关键一环。</p>
 *
 * <p>策略不接收也不产生连接：登录是"获取认证信息"，填充是"把认证信息写进请求"，建连是驱动的事。
 * 常规网站直接用 {@link AbstractAuthStrategy} 的默认前置/后置/填充，特殊站点只覆写需要变的那一个方法。</p>
 */
public interface AuthStrategy {

    /** 唯一 id，如 form-cookie / token-header / basic。 */
    String id();

    /**
     * 登录：按 url + 凭证组装真实登录请求并解析出授权对象。
     *
     * @return 授权对象；{@link LoginInfo#none()} 表示该站点不需要登录（建连即认证）
     */
    LoginInfo login(MucpUrl url, Credential credential) throws MucpException;

    /**
     * 填充：把授权对象写进真实请求的头。默认实现见 {@link AbstractAuthStrategy#fill}。
     *
     * <p>自定义头、签名参数等差异化站点覆写本方法即可，登录与建连都不用动。</p>
     */
    void fill(Map<String, String> headers, LoginInfo info);

    /**
     * 续期：授权过期或请求被拒（401/403）时重新获取认证信息。
     *
     * <p>默认就是再登录一次；需要 refresh_token、签名轮换的站点覆写本方法。
     * 接口仍只有三个实现方法——续期有默认实现，用户不写也能工作。</p>
     */
    default LoginInfo renew(MucpUrl url, Credential credential, LoginInfo expired) throws MucpException {
        return login(url, credential);
    }
}
