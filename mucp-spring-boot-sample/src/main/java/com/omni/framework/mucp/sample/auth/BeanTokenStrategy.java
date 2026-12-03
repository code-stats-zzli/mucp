package com.omni.framework.mucp.sample.auth;

import com.omni.framework.mucp.auth.login.LoginForm;
import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.login.LoginResponse;
import com.omni.framework.mucp.auth.strategy.AbstractAuthStrategy;

/**
 * Spring Bean 形式策略示例：由 starter 自动收集并注册，可持有其他 Bean 依赖。
 *
 * <p>只覆写后置处理——登录请求照旧，token 的提取规则换成自己的；
 * 前置组装与执行都沿用默认实现。</p>
 */
public class BeanTokenStrategy extends AbstractAuthStrategy {

    @Override
    public String id() {
        return "bean-token";
    }

    @Override
    protected LoginInfo postLogin(LoginForm form, LoginResponse response) {
        String token = extractToken(response.getBody());
        if (token == null) {
            token = response.header("X-Auth-Token");
        }
        return token == null ? LoginInfo.none()
                : LoginInfo.of(id(), token, "tokenref://bean-token/" + form.getUrl(), null);
    }
}
