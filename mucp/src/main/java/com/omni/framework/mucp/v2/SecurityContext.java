package com.omni.framework.mucp.v2;

import com.omni.framework.mucp.auth.AuthState;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 认证上下文：一次成功认证的产物，活对象，可被多条 Lease 共享。
 *
 * <p>内部包 v1 的 {@link AuthState} 作为可填充的授权态快照，
 * 这样 v1 连接器零改动即可消费；CAS / OIDC 的 token 刷新由
 * {@link AuthFlow#refresh(SecurityContext)} 更新本对象后对所有连接立即可见。</p>
 */
public final class SecurityContext {

    private final String contextRef;
    private final String flowId;
    private final Principal principal;
    private final AuthState state;
    private final Map<String, String> claims;
    private final boolean refreshable;
    private final long expiresAt;
    private final long createdAt;

    public SecurityContext(String contextRef, String flowId, Principal principal, AuthState state,
                           Map<String, String> claims, boolean refreshable, long expiresAt) {
        this.contextRef = contextRef == null ? "ctx://" + UUID.randomUUID().toString() : contextRef;
        this.flowId = flowId;
        this.principal = principal;
        this.state = state == null ? AuthState.none() : state;
        this.claims = claims == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(claims));
        this.refreshable = refreshable;
        this.expiresAt = expiresAt <= 0 && state != null ? state.expiresAtMillis() : expiresAt;
        this.createdAt = System.currentTimeMillis();
    }

    public static SecurityContext of(String flowId, Principal principal, AuthState state,
                                     Map<String, String> claims, boolean refreshable) {
        return new SecurityContext(null, flowId, principal, state, claims, refreshable, 0L);
    }

    public String contextRef() { return contextRef; }
    public String flowId() { return flowId; }
    public Principal principal() { return principal; }
    public AuthState state() { return state; }
    public Map<String, String> claims() { return claims; }
    public boolean refreshable() { return refreshable; }
    public long expiresAt() { return expiresAt; }
    public long createdAt() { return createdAt; }

    public boolean expiring() {
        return state.expired() || (expiresAt > 0
                && System.currentTimeMillis() >= expiresAt - 30_000L);
    }

    /** 安全的日志描述：只输出引用与方案，不输出 token 值。 */
    public String describe() {
        return "SecurityContext{" + contextRef + ", flow=" + flowId
                + ", scheme=" + state.scheme().code() + "}";
    }
}
