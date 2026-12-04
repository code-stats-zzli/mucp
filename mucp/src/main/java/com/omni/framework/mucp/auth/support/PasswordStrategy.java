package com.omni.framework.mucp.auth.support;

import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.handshake.LoginForm;
import com.omni.framework.mucp.auth.handshake.LoginResponse;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 密码直连：数据库 / SSH / 邮件在协议握手时认证，没有独立的登录请求。
 *
 * <p>凭证由驱动直接交给原生客户端，这里只声明"不需要登录"。
 * 它存在的意义是让"建连即认证"也成为一条显式策略，而不是 null 或隐式分支。</p>
 */
public class PasswordStrategy extends AbstractAuthStrategy {

    private final String id;

    public PasswordStrategy(String id) {
        this.id = id;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public boolean highRisk() {
        return true;
    }

    @Override
    protected LoginForm preLogin(MucpUrl url, Credential credential) {
        return null;
    }

    @Override
    protected AuthState postLogin(LoginForm form, LoginResponse response) {
        return AuthState.none();
    }
}
