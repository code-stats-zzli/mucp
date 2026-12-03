package com.omni.framework.mucp.auth.strategy;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.login.LoginForm;
import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.login.LoginResponse;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内置授权方案。
 *
 * <p>{@link #FORM_COOKIE} 就是"常规网站"的默认实现：前置表单登录、后置取 Cookie / token、
 * 填充写 Cookie / Authorization 头，一行代码都不用写。其余方案只覆写差异的那一步。</p>
 */
public final class DefaultAuthStrategies {

    private DefaultAuthStrategies() {
    }

    /** 常规网站：默认前置 + 默认后置 + 默认填充，不做任何覆写。 */
    public static final AuthStrategy FORM_COOKIE = new AbstractAuthStrategy() {
        @Override
        public String id() {
            return "form-cookie";
        }
    };

    /** API 站点：后置只认 token，不取 Cookie。 */
    public static final AuthStrategy TOKEN_HEADER = new AbstractAuthStrategy() {
        @Override
        public String id() {
            return "token-header";
        }

        @Override
        protected LoginInfo postLogin(LoginForm form, LoginResponse response) {
            String token = extractToken(response.getBody());
            return token == null ? LoginInfo.none()
                    : LoginInfo.of(id(), token, "tokenref://header/" + form.getUrl(), null);
        }
    };

    /** Basic 认证：前置换成 Authorization 头，填充直接用这个头。 */
    public static final AuthStrategy BASIC = new AbstractAuthStrategy() {
        @Override
        public String id() {
            return "basic";
        }

        @Override
        public boolean highRisk() {
            return true;
        }

        @Override
        protected LoginForm preLogin(MucpUrl url, Credential credential) {
            if (credential == null || !credential.hasSecret()) {
                return null;
            }
            String plain = credential.getUsername() + ":" + credential.getSecret();
            Map<String, String> headers = new LinkedHashMap<String, String>();
            headers.put("Authorization", "Basic "
                    + java.util.Base64.getEncoder().encodeToString(
                    plain.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            return new LoginForm(loginUrl(url), "GET", null, null, headers);
        }

        @Override
        protected LoginInfo postLogin(LoginForm form, LoginResponse response) {
            return LoginInfo.of(id(), form.getHeaders().get("Authorization"),
                    "tokenref://basic/" + form.getUrl(), null);
        }
    };

    /** 密码类（数据库 / SSH）：建连即认证，没有登录信息，也不需要填充。 */
    public static final AuthStrategy PASSWORD = new AbstractAuthStrategy() {
        @Override
        public String id() {
            return "password";
        }

        @Override
        public boolean highRisk() {
            return true;
        }

        @Override
        protected LoginForm preLogin(MucpUrl url, Credential credential) {
            return null;
        }
    };

    /** 邮件：IMAP 建连时认证，没有登录信息。 */
    public static final AuthStrategy IMAP_PASSWORD = new AbstractAuthStrategy() {
        @Override
        public String id() {
            return "imap-password";
        }

        @Override
        public boolean highRisk() {
            return true;
        }

        @Override
        protected LoginForm preLogin(MucpUrl url, Credential credential) {
            return null;
        }
    };
}
