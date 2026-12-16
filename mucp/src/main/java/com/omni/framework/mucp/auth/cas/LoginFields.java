package com.omni.framework.mucp.auth.cas;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 从登录页解析出的可提交字段：form action + 隐藏字段 + 验证码标记。 */
public final class LoginFields {

    private final String action;
    private final String method;
    private final Map<String, String> hidden;
    private final boolean captchaPresent;
    private final String captchaImageUrl;
    private final String errorMessage;

    public LoginFields(String action, String method, Map<String, String> hidden,
                       boolean captchaPresent, String captchaImageUrl, String errorMessage) {
        this.action = action;
        this.method = method == null || method.trim().isEmpty() ? "POST" : method.toUpperCase();
        this.hidden = hidden == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(hidden));
        this.captchaPresent = captchaPresent;
        this.captchaImageUrl = captchaImageUrl;
        this.errorMessage = errorMessage;
    }

    public String action() { return action; }
    public String method() { return method; }
    public Map<String, String> hidden() { return hidden; }
    public boolean captchaPresent() { return captchaPresent; }
    public String captchaImageUrl() { return captchaImageUrl; }
    public String errorMessage() { return errorMessage; }
    public boolean hasError() { return errorMessage != null && !errorMessage.trim().isEmpty(); }
}
