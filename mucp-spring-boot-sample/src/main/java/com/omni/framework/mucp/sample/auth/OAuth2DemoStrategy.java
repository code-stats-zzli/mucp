package com.omni.framework.mucp.sample.auth;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.handshake.LoginForm;
import com.omni.framework.mucp.auth.support.AbstractAuthStrategy;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 配置驱动示例：在 application.yml 的 mucp.auth-strategies 中声明 className，
 * 由 DefaultAuthStrategyRegistry 反射加载；端点用 authStrategy: oauth2-demo 指定。
 *
 * <p>只覆写前置处理——把默认的表单登录换成 token 端点；后置沿用默认（从响应体取 token）。</p>
 */
public class OAuth2DemoStrategy extends AbstractAuthStrategy {

    @Override
    public String id() {
        return "oauth2-demo";
    }

    @Override
    protected LoginForm preLogin(MucpUrl url, Credential credential) {
        if (credential == null || !credential.hasSecret()) {
            return null;
        }
        String tokenUrl = url.param("tokenUrl", loginUrl(url));
        String body = "grant_type=password"
                + "&username=" + enc(credential.getUsername())
                + "&password=" + enc(credential.getSecret());
        return LoginForm.json(tokenUrl, body, null);
    }

    private static String enc(String value) {
        try {
            return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return "";
        }
    }
}
