package com.omni.framework.mucp.auth.handshake;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 登录握手响应：状态码 + 响应体 + 头 + Set-Cookie 列表，供后置处理提取授权态。 */
public final class LoginResponse {

    private final int status;
    private final String body;
    private final Map<String, String> headers;
    private final List<String> cookies;

    public LoginResponse(int status, String body, Map<String, String> headers, List<String> cookies) {
        this.status = status;
        this.body = body == null ? "" : body;
        this.headers = headers == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(headers));
        this.cookies = cookies == null
                ? Collections.<String>emptyList() : Collections.unmodifiableList(cookies);
    }

    public boolean isSuccess() {
        return status >= 200 && status < 400;
    }

    public int getStatus() { return status; }
    public String getBody() { return body; }

    public String header(String name) {
        if (name == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (name.equalsIgnoreCase(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    public Map<String, String> getHeaders() { return headers; }
    public List<String> getCookies() { return cookies; }
}
