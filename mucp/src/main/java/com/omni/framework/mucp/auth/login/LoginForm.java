package com.omni.framework.mucp.auth.login;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 登录请求：前置处理组装出来的真实请求（地址、方法、表单体、头）。
 *
 * <p>它由策略的前置处理（{@code preLogin}）产出，承载"这家站点怎么登录"的差异；
 * {@code null} 表示不需要登录。</p>
 */
public final class LoginForm {

    private final String url;
    private final String method;
    private final String contentType;
    private final String body;
    private final Map<String, String> headers;

    public LoginForm(String url, String method, String contentType, String body,
                     Map<String, String> headers) {
        this.url = url;
        this.method = method == null ? "POST" : method;
        this.contentType = contentType;
        this.body = body;
        this.headers = headers == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(headers));
    }

    /** 常规网站：表单 POST。 */
    public static LoginForm form(String url, String body, Map<String, String> headers) {
        return new LoginForm(url, "POST",
                "application/x-www-form-urlencoded; charset=UTF-8", body, headers);
    }

    /** API 站点：JSON 换取 token。 */
    public static LoginForm json(String url, String body, Map<String, String> headers) {
        return new LoginForm(url, "POST", "application/json; charset=UTF-8", body, headers);
    }

    public String getUrl() { return url; }
    public String getMethod() { return method; }
    public String getContentType() { return contentType; }
    public String getBody() { return body; }
    public Map<String, String> getHeaders() { return headers; }
}
