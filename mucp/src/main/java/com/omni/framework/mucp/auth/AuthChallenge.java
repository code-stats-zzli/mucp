package com.omni.framework.mucp.auth;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 返回给调用方的挑战：只说"要做什么"，不含任何凭证或密钥。
 *
 * <p>验证码图片走 {@link #mediaRef()} 引用（DataRef 风格），不内嵌 base64、
 * 不进日志、不进模型上下文。</p>
 */
public final class AuthChallenge {

    private final ChallengeType type;
    private final String instruction;
    private final String targetUrl;
    private final String mediaRef;
    private final String attemptId;
    private final long expiresAt;
    private final Map<String, String> extras;

    public AuthChallenge(ChallengeType type, String instruction, String targetUrl,
                         String mediaRef, String attemptId, long expiresAt,
                         Map<String, String> extras) {
        this.type = type == null ? ChallengeType.NONE : type;
        this.instruction = instruction;
        this.targetUrl = targetUrl;
        this.mediaRef = mediaRef;
        this.attemptId = attemptId;
        this.expiresAt = expiresAt;
        this.extras = extras == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(extras));
    }

    public static AuthChallenge none() {
        return new AuthChallenge(ChallengeType.NONE, null, null, null, null, 0L, null);
    }

    public static AuthChallenge redirect(String targetUrl, String attemptId, long expiresAt) {
        return new AuthChallenge(ChallengeType.REDIRECT, "请在浏览器完成登录", targetUrl,
                null, attemptId, expiresAt, null);
    }

    public static AuthChallenge captcha(ChallengeType type, String mediaRef,
                                        String attemptId, long expiresAt) {
        return new AuthChallenge(type, "请输入验证码", null, mediaRef, attemptId, expiresAt, null);
    }

    public ChallengeType type() { return type; }
    public String instruction() { return instruction; }
    public String targetUrl() { return targetUrl; }
    public String mediaRef() { return mediaRef; }
    public String attemptId() { return attemptId; }
    public long expiresAt() { return expiresAt; }
    public Map<String, String> extras() { return extras; }
    public boolean requiresUser() { return type != ChallengeType.NONE; }
}
