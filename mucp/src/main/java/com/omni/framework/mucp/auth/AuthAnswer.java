package com.omni.framework.mucp.auth;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** resume 请求携带的应答：答案 + 一次性 state + 可选附加字段。 */
public final class AuthAnswer {

    private final String attemptId;
    private final String state;
    private final String code;
    private final String factor;
    private final Map<String, String> extras;

    public AuthAnswer(String attemptId, String state, String code, String factor,
                      Map<String, String> extras) {
        this.attemptId = attemptId;
        this.state = state;
        this.code = code;
        this.factor = factor;
        this.extras = extras == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(extras));
    }

    public static AuthAnswer of(String attemptId, String code) {
        return new AuthAnswer(attemptId, null, code, null, null);
    }

    public static AuthAnswer callback(String attemptId, String state, String code) {
        return new AuthAnswer(attemptId, state, code, null, null);
    }

    public String attemptId() { return attemptId; }
    public String state() { return state; }
    public String code() { return code; }
    public String factor() { return factor; }
    public Map<String, String> extras() { return extras; }
}
