package com.omni.framework.mucp.auth.handshake;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 登录握手请求：策略前置处理组装出来的真实请求（地址、方法、表单体、头）。
 *
 * <p>它是策略实现的内部报文，不是对外契约——只被登录模板与自定义策略使用。
 * 由 {@code preLogin} 产出，{@code null} 表示不需要登录。</p>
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

    /** 追加/替换一个头，返回新对象（报文不可变，改一处不污染原件）。 */
    public LoginForm withHeader(String name, String value) {
        if (name == null || name.trim().isEmpty()) {
            return this;
        }
        Map<String, String> merged = new LinkedHashMap<String, String>(headers);
        merged.put(name, value);
        return new LoginForm(url, method, contentType, body, merged);
    }

    public String getUrl() { return url; }
    public String getMethod() { return method; }
    public String getContentType() { return contentType; }
    public String getBody() { return body; }
    public Map<String, String> getHeaders() { return headers; }
}
