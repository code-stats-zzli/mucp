package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpException;

/** 认证中间态仓库；多实例部署必须换成共享 KV（Redis）。 */
public interface AuthAttemptStore {

    void save(AuthAttempt attempt) throws MucpException;

    /** 原子取出并标记消费（防重放）。重复取返回 null。 */
    AuthAttempt take(String attemptId) throws MucpException;

    /** 只读查看，不消费。 */
    AuthAttempt peek(String attemptId);

    void remove(String attemptId);

    /** 清理过期 attempt。 */
    int evictExpired();
}
