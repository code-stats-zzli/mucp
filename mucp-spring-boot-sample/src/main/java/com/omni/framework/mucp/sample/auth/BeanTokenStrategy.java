package com.omni.framework.mucp.sample.auth;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.handshake.LoginForm;
import com.omni.framework.mucp.auth.handshake.LoginResponse;
import com.omni.framework.mucp.auth.support.AbstractAuthStrategy;

/**
 * Spring Bean 形式策略示例：由 starter 自动收集并注册，可持有其他 Bean 依赖。
 *
 * <p>只覆写后置处理——登录请求照旧，token 的提取规则换成自己的；
 * 前置组装、执行与请求头填充都沿用默认实现。</p>
 */
public class BeanTokenStrategy extends AbstractAuthStrategy {

    @Override
    public String id() {
        return "bean-token";
    }

    @Override
    protected AuthState postLogin(LoginForm form, LoginResponse response) {
        String token = extractToken(response.getBody());
        if (token == null) {
            token = response.header("X-Auth-Token");
        }
        return token == null ? AuthState.none()
                : AuthState.of(AuthScheme.BEARER, token,
                "tokenref://bean-token/" + form.getUrl(), 0L);
    }
}
