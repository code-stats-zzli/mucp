package com.omni.framework.mucp.auth;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** 单实例 / 测试用 attempt 仓库；ConcurrentHashMap + 惰性 TTL 清理。 */
public final class InMemoryAuthAttemptStore implements AuthAttemptStore {

    private final ConcurrentMap<String, AuthAttempt> attempts = new ConcurrentHashMap<String, AuthAttempt>();

    @Override
    public void save(AuthAttempt attempt) {
        attempts.put(attempt.attemptId(), attempt);
    }

    @Override
    public AuthAttempt take(String attemptId) {
        AuthAttempt attempt = attempts.get(attemptId);
        if (attempt == null) {
            return null;
        }
        if (attempt.expired()) {
            attempts.remove(attemptId);
            return null;
        }
        // 原子消费：只有抢到的调用方拿到 attempt
        return attempts.remove(attemptId, attempt) ? attempt : null;
    }

    @Override
    public AuthAttempt peek(String attemptId) {
        AuthAttempt attempt = attempts.get(attemptId);
        return attempt != null && attempt.expired() ? null : attempt;
    }

    @Override
    public void remove(String attemptId) {
        attempts.remove(attemptId);
    }

    @Override
    public int evictExpired() {
        int removed = 0;
        for (String id : attempts.keySet()) {
            AuthAttempt a = attempts.get(id);
            if (a != null && a.expired() && attempts.remove(id, a)) {
                removed++;
            }
        }
        return removed;
    }

    public int size() { return attempts.size(); }
}
