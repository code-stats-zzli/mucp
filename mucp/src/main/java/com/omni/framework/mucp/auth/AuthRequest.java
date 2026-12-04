package com.omni.framework.mucp.auth;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 待授权的请求：只暴露"认证能改动的部分"——方法、目标、请求头、查询参数。
 *
 * <p>为什么不是一个 {@code Map<String, String>}：签名类认证要对 method + target 做摘要，
 * query 类认证要往地址里加参数。只给一张头表，这两类永远做不了。</p>
 *
 * <p>它协议中立：不依赖 {@code HttpURLConnection}，连接器负责把结果写回自己的请求对象。
 * 数据库 / SSH / 邮件这类没有 HTTP 头的域不使用它——它们走 {@link AuthMode#EMBEDDED}。</p>
 */
public final class AuthRequest {

    private final String method;
    private final String target;
    private final Map<String, String> headers = new LinkedHashMap<String, String>();
    private final Map<String, String> query = new LinkedHashMap<String, String>();

    private AuthRequest(String method, String target) {
        this.method = method == null ? "GET" : method;
        this.target = target;
    }

    public static AuthRequest of(String method, String target) {
        return new AuthRequest(method, target);
    }

    /** 请求方法，签名需要。 */
    public String method() {
        return method;
    }

    /** 原始目标地址（未拼 query）。 */
    public String target() {
        return target;
    }

    public AuthRequest header(String name, String value) {
        if (name != null && !name.trim().isEmpty() && value != null) {
            headers.put(name.trim(), value);
        }
        return this;
    }

    public boolean hasHeader(String name) {
        return name != null && headers.containsKey(name);
    }

    public String header(String name) {
        return name == null ? null : headers.get(name);
    }

    public AuthRequest query(String name, String value) {
        if (name != null && !name.trim().isEmpty() && value != null) {
            query.put(name.trim(), value);
        }
        return this;
    }

    public Map<String, String> headers() {
        return Collections.unmodifiableMap(headers);
    }

    public Map<String, String> query() {
        return Collections.unmodifiableMap(query);
    }

    /** 拼上查询参数后的地址；没有参数时原样返回。 */
    public String resolvedTarget() {
        if (query.isEmpty() || target == null) {
            return target;
        }
        StringBuilder resolved = new StringBuilder(target);
        resolved.append(target.indexOf('?') < 0 ? '?' : '&');
        boolean first = true;
        for (Map.Entry<String, String> entry : query.entrySet()) {
            if (!first) {
                resolved.append('&');
            }
            resolved.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
            first = false;
        }
        return resolved.toString();
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return value;
        }
    }
}
