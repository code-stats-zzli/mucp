package com.omni.framework.mucp.auth;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * 授权态：一次认证得到的结果。
 *
 * <p>三个部分：<b>方案</b>（放哪里）、<b>值</b>（Cookie 串 / token / base64 / API Key 原文）、
 * <b>有效期</b>（何时该续期）。</p>
 *
 * <p>它是唯一表达"有 / 没有认证"的类型：没有认证就是 {@link #none()}，
 * 不用 {@code null} 也不另设布尔方法。这样调用方只有一条分支要写。</p>
 *
 * <p>值仅存内存，绝不写日志；对外展示只用 {@link #tokenRef()} 与脱敏后的字符串。
 * 需要换头名（{@code X-Auth-Token} 等）时用 {@link #withHeader(String)}，不改方案。</p>
 */
public final class AuthState {

    /** 提前续期窗口：剩余不足 30 秒就当作已过期，避免请求打到边界上。 */
    private static final long RENEW_AHEAD_MS = 30_000L;

    private static final AuthState NONE =
            new AuthState(AuthScheme.NONE, null, null, null, 0L, 0L);

    private final AuthScheme scheme;
    private final String value;
    private final String header;
    private final String tokenRef;
    private final long issuedAtMillis;
    private final long expiresAtMillis;

    private AuthState(AuthScheme scheme, String value, String header, String tokenRef,
                      long issuedAtMillis, long expiresAtMillis) {
        this.scheme = scheme == null ? AuthScheme.NONE : scheme;
        this.value = value;
        this.header = header;
        this.tokenRef = tokenRef;
        this.issuedAtMillis = issuedAtMillis;
        this.expiresAtMillis = expiresAtMillis;
    }

    /** 建连即认证，没有额外的授权态。 */
    public static AuthState none() {
        return NONE;
    }

    public static AuthState of(AuthScheme scheme, String value, String tokenRef, long expiresAtMillis) {
        return new AuthState(scheme, value, null, tokenRef, System.currentTimeMillis(), expiresAtMillis);
    }

    public static AuthState of(AuthScheme scheme, String value, String header,
                               String tokenRef, long expiresAtMillis) {
        return new AuthState(scheme, value, header, tokenRef, System.currentTimeMillis(), expiresAtMillis);
    }

    /** 兼容按字符串方案构造；有效期接受 ISO-8601。 */
    public static AuthState of(String scheme, String value, String tokenRef, String expiresAtIso) {
        return new AuthState(AuthScheme.of(scheme), value, null, tokenRef,
                System.currentTimeMillis(), parseMillis(expiresAtIso));
    }

    /** 换一个携带头名（Bearer / API Key 常见），方案与值不变。 */
    public AuthState withHeader(String header) {
        return new AuthState(scheme, value, header, tokenRef, issuedAtMillis, expiresAtMillis);
    }

    public AuthScheme scheme() {
        return scheme;
    }

    /** 真实值：Cookie 串、token、base64 或 API Key；仅内存使用。 */
    public String value() {
        return value;
    }

    /** 携带头名；{@code null} 表示用方案默认头。 */
    public String header() {
        return header;
    }

    /** 引用描述（sessionref:// / tokenref://），用于会话记录与展示。 */
    public String tokenRef() {
        return tokenRef;
    }

    public long issuedAtMillis() {
        return issuedAtMillis;
    }

    /** 过期时间（epoch 毫秒）；0 表示不失效。 */
    public long expiresAtMillis() {
        return expiresAtMillis;
    }

    /** 过期时间（ISO-8601）；不失效时为 {@code null}。 */
    public String expiresAtIso() {
        return expiresAtMillis <= 0 ? null : Instant.ofEpochMilli(expiresAtMillis).toString();
    }

    /** 是否有可填充的真实值。 */
    public boolean present() {
        return value != null && !value.trim().isEmpty();
    }

    /** 是否已过期（含提前续期窗口）。 */
    public boolean expired() {
        return expired(System.currentTimeMillis());
    }

    public boolean expired(long nowMillis) {
        return expiresAtMillis > 0 && nowMillis >= expiresAtMillis - RENEW_AHEAD_MS;
    }

    /** 剩余有效期（毫秒）；不失效时返回 {@link Long#MAX_VALUE}。 */
    public long remainingMillis() {
        return expiresAtMillis <= 0 ? Long.MAX_VALUE : expiresAtMillis - System.currentTimeMillis();
    }

    /** 安全的日志描述：不输出值本身。 */
    public String describe() {
        return "AuthState{" + scheme.code() + ", value=" + (present() ? "******" : "-")
                + ", tokenRef=" + tokenRef + ", expiresAt=" + expiresAtIso() + "}";
    }

    @Override
    public String toString() {
        return describe();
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
