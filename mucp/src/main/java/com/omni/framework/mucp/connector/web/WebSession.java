package com.omni.framework.mucp.connector.web;

import com.omni.framework.mucp.auth.login.LoginAware;
import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;

import java.net.CookieManager;

/**
 * Web 会话句柄：装 Cookie 容器 + 授权对象 + 授权策略。
 *
 * <p>登录由驱动在建连时完成，结果就存在这里；连接器执行能力时按策略把授权对象
 * 填进真实请求。句柄是原生句柄，不再额外造传输对象。</p>
 */
public class WebSession implements LoginAware {

    private final CookieManager cookies;
    private volatile LoginInfo login;
    private volatile AuthStrategy strategy;

    public WebSession(CookieManager cookies) {
        this.cookies = cookies;
    }

    public CookieManager cookies() {
        return cookies;
    }

    /** 建连时写入：登录拿到的授权对象 + 用的策略。 */
    public void login(LoginInfo login, AuthStrategy strategy) {
        this.login = login;
        this.strategy = strategy;
    }

    @Override
    public LoginInfo loginInfo() {
        return login;
    }

    @Override
    public AuthStrategy authStrategy() {
        return strategy;
    }
}
