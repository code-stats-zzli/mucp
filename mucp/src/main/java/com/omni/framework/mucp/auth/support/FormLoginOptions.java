package com.omni.framework.mucp.auth.support;

import com.omni.framework.mucp.auth.AuthScheme;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 表单登录参数：把"这家站点怎么登录"的差异收敛成一组值。
 *
 * <p>内置策略 = 模板 + 默认参数；配置覆盖 = 模板 + 自定义参数。
 * 两者是同一份代码，所以"常见默认兜底"和"支持覆盖"不需要两套实现。</p>
 *
 * <p>全部字段可链式设置，{@link #defaults()} 给出常规网站的取值。</p>
 */
public final class FormLoginOptions {

    private String loginPath;
    private String method = "POST";
    private String contentType = "application/x-www-form-urlencoded; charset=UTF-8";
    private String usernameField = "username";
    private String passwordField = "password";
    private Map<String, String> extraFields = new LinkedHashMap<String, String>();
    private Map<String, String> headers = new LinkedHashMap<String, String>();
    private AuthScheme scheme = AuthScheme.COOKIE;
    private String headerName;
    private int timeoutMs = 5000;

    private FormLoginOptions() {
    }

    public static FormLoginOptions defaults() {
        return new FormLoginOptions();
    }

    /** 登录地址：完整 URL 或用 {@code /} 开头的路径（拼在站点根地址后面）。 */
    public FormLoginOptions loginPath(String loginPath) {
        this.loginPath = loginPath;
        return this;
    }

    public FormLoginOptions method(String method) {
        if (method != null && !method.trim().isEmpty()) {
            this.method = method.trim();
        }
        return this;
    }

    public FormLoginOptions contentType(String contentType) {
        if (contentType != null && !contentType.trim().isEmpty()) {
            this.contentType = contentType;
        }
        return this;
    }

    public FormLoginOptions usernameField(String usernameField) {
        if (usernameField != null && !usernameField.trim().isEmpty()) {
            this.usernameField = usernameField.trim();
        }
        return this;
    }

    public FormLoginOptions passwordField(String passwordField) {
        if (passwordField != null && !passwordField.trim().isEmpty()) {
            this.passwordField = passwordField.trim();
        }
        return this;
    }

    /** 额外表单字段：验证码固定值、rememberMe 等。 */
    public FormLoginOptions field(String name, String value) {
        if (name != null && !name.trim().isEmpty()) {
            this.extraFields.put(name.trim(), value);
        }
        return this;
    }

    public FormLoginOptions fields(Map<String, String> fields) {
        if (fields != null) {
            for (Map.Entry<String, String> entry : fields.entrySet()) {
                field(entry.getKey(), entry.getValue());
            }
        }
        return this;
    }

    /** 登录请求附带的头（Accept、Referer 等）。 */
    public FormLoginOptions header(String name, String value) {
        if (name != null && !name.trim().isEmpty()) {
            this.headers.put(name.trim(), value);
        }
        return this;
    }

    /** 期望的携带方式；默认 Cookie，没有 Set-Cookie 时仍会回落 token。 */
    public FormLoginOptions scheme(AuthScheme scheme) {
        if (scheme != null) {
            this.scheme = scheme;
        }
        return this;
    }

    /** 自定义携带头名（{@code X-Auth-Token} 等）；null 表示用方案默认头。 */
    public FormLoginOptions headerName(String headerName) {
        this.headerName = headerName;
        return this;
    }

    public FormLoginOptions timeoutMs(int timeoutMs) {
        if (timeoutMs > 0) {
            this.timeoutMs = timeoutMs;
        }
        return this;
    }

    public String loginPath() { return loginPath; }
    public String method() { return method; }
    public String contentType() { return contentType; }
    public String usernameField() { return usernameField; }
    public String passwordField() { return passwordField; }
    public Map<String, String> extraFields() { return Collections.unmodifiableMap(extraFields); }
    public Map<String, String> headers() { return Collections.unmodifiableMap(headers); }
    public AuthScheme scheme() { return scheme; }
    public String headerName() { return headerName; }
    public int timeoutMs() { return timeoutMs; }
}
