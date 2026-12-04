package com.omni.framework.mucp.auth.support;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.handshake.LoginForm;
import com.omni.framework.mucp.auth.handshake.LoginResponse;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 表单登录模板：前置表单 POST、后置取 Cookie / token，参数由 {@link FormLoginOptions} 提供。
 *
 * <p>{@code new FormLoginStrategy("form-cookie")} 就是内置默认；换站点只换参数，不写类。
 * 需要额外签名或特殊前置逻辑时继承本类覆写 {@link #preLogin(MucpUrl, Credential)}。</p>
 */
public class FormLoginStrategy extends AbstractAuthStrategy {

    private final String id;
    private final FormLoginOptions options;

    public FormLoginStrategy(String id) {
        this(id, FormLoginOptions.defaults());
    }

    public FormLoginStrategy(String id, FormLoginOptions options) {
        this.id = id;
        this.options = options == null ? FormLoginOptions.defaults() : options;
    }

    protected FormLoginOptions options() {
        return options;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    protected int connectTimeoutMs() {
        return options.timeoutMs();
    }

    @Override
    protected int readTimeoutMs() {
        return options.timeoutMs();
    }

    @Override
    protected LoginForm preLogin(MucpUrl url, Credential credential) {
        if (!usable(credential)) {
            return null;
        }
        Map<String, String> headers = new LinkedHashMap<String, String>(options.headers());
        if (!headers.containsKey("Accept")) {
            headers.put("Accept", "text/html,application/json");
        }
        return new LoginForm(loginUrl(url, options.loginPath()), options.method(),
                options.contentType(), formBody(credential), headers);
    }

    @Override
    protected AuthState postLogin(LoginForm form, LoginResponse response) {
        long expiresAt = expiryOf(response);
        String cookie = joinCookies(response.getCookies());
        if (cookie != null) {
            return AuthState.of(AuthScheme.COOKIE, cookie, options.headerName(),
                    tokenRef(AuthScheme.COOKIE, form.getUrl()), expiresAt);
        }
        String token = extractToken(response.getBody());
        if (token != null) {
            return AuthState.of(AuthScheme.BEARER, token, options.headerName(),
                    tokenRef(AuthScheme.BEARER, form.getUrl()), expiresAt);
        }
        return AuthState.none();
    }

    /** 表单体：用户名 / 密码 + 额外字段，全部 URL 编码。 */
    protected String formBody(Credential credential) {
        StringBuilder body = new StringBuilder();
        body.append(encode(options.usernameField())).append('=')
                .append(encode(credential.getUsername()));
        body.append('&').append(encode(options.passwordField())).append('=')
                .append(encode(credential.getSecret()));
        for (Map.Entry<String, String> entry : options.extraFields().entrySet()) {
            body.append('&').append(encode(entry.getKey())).append('=')
                    .append(encode(entry.getValue()));
        }
        return body.toString();
    }

    /** 登录地址：完整 URL 原样使用，路径拼在站点根地址后面，缺省为站点根。 */
    protected static String loginUrl(MucpUrl url, String loginPath) {
        if (loginPath == null || loginPath.trim().isEmpty()) {
            return loginUrl(url);
        }
        String path = loginPath.trim();
        if (path.startsWith("http://") || path.startsWith("https://")) {
            return path;
        }
        String base = baseUrl(url);
        return path.startsWith("/") ? base + path : base + "/" + path;
    }
}
