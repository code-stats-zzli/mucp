package com.omni.framework.mucp.auth.login;

import com.omni.framework.mucp.auth.AuthScheme;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * 登录信息：一次登录解析出来的结果。
 *
 * <p>三部分：<b>方案</b>（怎么携带）、<b>值</b>（Cookie 串或 token 原文）、<b>有效期</b>
 * （何时该续期）。方案用枚举，填充逻辑可穷举；有效期是授权能否长期可用的关键——
 * 之前只搬运不消费，401 只能等上层重连。</p>
 *
 * <p>值仅存内存，绝不写日志；对外展示只用 {@link #getTokenRef()} 与脱敏后的字符串。</p>
 */
public final class LoginInfo {

    /** 提前续期窗口：剩余不足 30 秒就当作已过期，避免请求打到边界上。 */
    private static final long RENEW_AHEAD_MS = 30_000L;

    private final AuthScheme scheme;
    private final String value;
    private final String tokenRef;
    private final long issuedAtMillis;
    private final long expiresAtMillis;

    private LoginInfo(AuthScheme scheme, String value, String tokenRef,
                      long issuedAtMillis, long expiresAtMillis) {
        this.scheme = scheme == null ? AuthScheme.NONE : scheme;
        this.value = value;
        this.tokenRef = tokenRef;
        this.issuedAtMillis = issuedAtMillis;
        this.expiresAtMillis = expiresAtMillis;
    }

    public static LoginInfo of(AuthScheme scheme, String value, String tokenRef, long expiresAtMillis) {
        return new LoginInfo(scheme, value, tokenRef, System.currentTimeMillis(), expiresAtMillis);
    }

    /** 兼容按字符串方案构造（策略 id 或配置值）；有效期接受 ISO-8601。 */
    public static LoginInfo of(String scheme, String value, String tokenRef, String expiresAtIso) {
        return new LoginInfo(AuthScheme.of(scheme), value, tokenRef,
                System.currentTimeMillis(), parseMillis(expiresAtIso));
    }

    /** 建连即认证，没有额外的登录信息。 */
    public static LoginInfo none() {
        return new LoginInfo(AuthScheme.NONE, null, null, System.currentTimeMillis(), 0L);
    }

    public AuthScheme scheme() {
        return scheme;
    }

    /** 展示用字符串方案；内部判断请用 {@link #scheme()}。 */
    public String getScheme() {
        return scheme.code();
    }

    /** 真实值：Cookie 串或 token 原文；仅内存使用。 */
    public String getValue() {
        return value;
    }

    /** 引用描述（sessionref:// / tokenref://），用于会话记录与展示。 */
    public String getTokenRef() {
        return tokenRef;
    }

    public long getIssuedAtMillis() {
        return issuedAtMillis;
    }

    /** 过期时间（epoch 毫秒）；0 表示不失效。 */
    public long getExpiresAtMillis() {
        return expiresAtMillis;
    }

    /** 过期时间（ISO-8601）；不失效时为 {@code null}。 */
    public String getExpiresAt() {
        return expiresAtMillis <= 0 ? null : Instant.ofEpochMilli(expiresAtMillis).toString();
    }

    /** 是否已过期（含提前续期窗口）。 */
    public boolean isExpired() {
        return isExpired(System.currentTimeMillis());
    }

    public boolean isExpired(long nowMillis) {
        return expiresAtMillis > 0 && nowMillis >= expiresAtMillis - RENEW_AHEAD_MS;
    }

    /** 剩余有效期（毫秒）；不失效时返回 {@link Long#MAX_VALUE}。 */
    public long remainingMillis() {
        return expiresAtMillis <= 0 ? Long.MAX_VALUE : expiresAtMillis - System.currentTimeMillis();
    }

    public boolean isCookie() {
        return scheme == AuthScheme.COOKIE;
    }

    public boolean isBasic() {
        return scheme == AuthScheme.BASIC;
    }

    public boolean isNone() {
        return scheme == AuthScheme.NONE;
    }

    /** 是否有可填充的真实值。 */
    public boolean hasValue() {
        return value != null && !value.trim().isEmpty();
    }

    @Override
    public String toString() {
        return "LoginInfo{" + scheme.code() + ", value=" + (hasValue() ? "******" : "-")
                + ", tokenRef=" + tokenRef + ", expiresAt=" + getExpiresAt() + "}";
    }

    private static long parseMillis(String iso) {
        if (iso == null || iso.trim().isEmpty()) {
            return 0L;
        }
        try {
            return Instant.parse(iso.trim()).toEpochMilli();
        } catch (DateTimeParseException e) {
            return 0L;
        }
    }
}
