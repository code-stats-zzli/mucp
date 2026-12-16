package com.omni.framework.mucp.auth;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 跨请求存活的挂起态；存进 AuthAttemptStore，一次性消费。
 *
 * <p>安全约束：密码原文绝不进 attempt，只存 {@code credentialRef}；
 * Cookie / CSRF 等敏感态由调用方加密后再放进 {@link #data()}。</p>
 */
public final class AuthAttempt {

    public static final String PHASE_PREPARED = "PREPARED";
    public static final String PHASE_AWAITING_CALLBACK = "AWAITING_CALLBACK";
    public static final String PHASE_AWAITING_ANSWER = "AWAITING_ANSWER";
    public static final String PHASE_DONE = "DONE";
    public static final String PHASE_FAILED = "FAILED";

    private final String attemptId;
    private final String flowId;
    private final String state;
    private final String endpointKey;
    private final String phase;
    private final AuthChallenge lastChallenge;
    private final int attemptCount;
    private final int maxAttempts;
    private final long expiresAt;
    private final Map<String, String> data;

    public AuthAttempt(String attemptId, String flowId, String state, String endpointKey,
                       String phase, AuthChallenge lastChallenge, int attemptCount,
                       int maxAttempts, long expiresAt, Map<String, String> data) {
        this.attemptId = attemptId;
        this.flowId = flowId;
        this.state = state;
        this.endpointKey = endpointKey;
        this.phase = phase;
        this.lastChallenge = lastChallenge;
        this.attemptCount = attemptCount;
        this.maxAttempts = maxAttempts <= 0 ? 3 : maxAttempts;
        this.expiresAt = expiresAt;
        this.data = data == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(data));
    }

    /** 新 attempt：PREPARED 态，计数为 0。 */
    public static AuthAttempt create(String flowId, String state, String endpointKey, long ttlMs) {
        long now = System.currentTimeMillis();
        return new AuthAttempt(UUID.randomUUID().toString(), flowId, state, endpointKey,
                PHASE_PREPARED, null, 0, 3, ttlMs > 0 ? now + ttlMs : 0L, null);
    }

    public AuthAttempt with(String newPhase, AuthChallenge challenge, Map<String, String> newData) {
        return new AuthAttempt(attemptId, flowId, state, endpointKey, newPhase, challenge,
                attemptCount, maxAttempts, expiresAt, newData);
    }

    public AuthAttempt nextAttempt(AuthChallenge challenge, Map<String, String> newData) {
        return new AuthAttempt(UUID.randomUUID().toString(), flowId, state, endpointKey,
                PHASE_AWAITING_ANSWER, challenge, attemptCount + 1, maxAttempts,
                System.currentTimeMillis() + 120_000L, newData);
    }

    public String attemptId() { return attemptId; }
    public String flowId() { return flowId; }
    public String state() { return state; }
    public String endpointKey() { return endpointKey; }
    public String phase() { return phase; }
    public AuthChallenge lastChallenge() { return lastChallenge; }
    public int attemptCount() { return attemptCount; }
    public int maxAttempts() { return maxAttempts; }
    public long expiresAt() { return expiresAt; }
    public Map<String, String> data() { return data; }

    public boolean expired() {
        return expiresAt > 0 && System.currentTimeMillis() >= expiresAt;
    }

    public boolean overLimit() {
        return attemptCount >= maxAttempts;
    }
}
