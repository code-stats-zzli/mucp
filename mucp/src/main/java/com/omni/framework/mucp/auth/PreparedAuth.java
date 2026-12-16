package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.auth.AuthCarrier;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * prepare 的产物：一次认证的初始输入，尚未跨请求。
 *
 * <p>state / nonce / PKCE verifier 在此生成，避免认证中间态散落到连接或静态变量。</p>
 */
public final class PreparedAuth {

    private final String attemptId;
    private final MucpUrl url;
    private final Principal principal;
    private final AuthCarrier carrier;
    private final String state;
    private final String nonce;
    private final String endpointKey;
    private final Map<String, String> options;
    private final long createdAt;
    private final long expiresAt;

    public PreparedAuth(String attemptId, MucpUrl url, Principal principal, AuthCarrier carrier,
                        String state, String nonce, String endpointKey,
                        Map<String, String> options, long ttlMs) {
        this.attemptId = attemptId == null ? UUID.randomUUID().toString() : attemptId;
        this.url = url;
        this.principal = principal;
        this.carrier = carrier;
        this.state = state;
        this.nonce = nonce;
        this.endpointKey = endpointKey;
        this.options = options == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(options));
        this.createdAt = System.currentTimeMillis();
        this.expiresAt = ttlMs > 0 ? this.createdAt + ttlMs : 0L;
    }

    public static PreparedAuth of(MucpUrl url, Principal principal, AuthCarrier carrier,
                                  String state, String nonce, String endpointKey,
                                  Map<String, String> options, long ttlMs) {
        return new PreparedAuth(null, url, principal, carrier, state, nonce, endpointKey,
                options, ttlMs);
    }

    public String attemptId() { return attemptId; }
    public MucpUrl url() { return url; }
    public Principal principal() { return principal; }
    public AuthCarrier carrier() { return carrier; }
    public String state() { return state; }
    public String nonce() { return nonce; }
    public String endpointKey() { return endpointKey; }
    public Map<String, String> options() { return options; }
    public long createdAt() { return createdAt; }
    public long expiresAt() { return expiresAt; }
    public boolean expired() { return expiresAt > 0 && System.currentTimeMillis() >= expiresAt; }
}
