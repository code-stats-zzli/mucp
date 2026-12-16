package com.omni.framework.mucp.v2;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * v2 认证引擎：把 AuthFlow 的五阶段串成上层可调用的门面。
 *
 * <p>它只管认证状态机（prepare → challenge → verify → resume → refresh），
 * 不碰连接与能力——那是 v1 驱动/连接器骨架的事。这样 v2 与 v1 通过
 * "SecurityContext → AuthState" 一行适配衔接，互不侵入。</p>
 */
public final class V2Engine {

    private final ConcurrentMap<String, AuthFlow> flows = new ConcurrentHashMap<String, AuthFlow>();
    private final AuthAttemptStore attempts;
    private final ConcurrentMap<String, SecurityContext> contexts =
            new ConcurrentHashMap<String, SecurityContext>();

    public V2Engine() {
        this(new InMemoryAuthAttemptStore());
    }

    public V2Engine(AuthAttemptStore attempts) {
        this.attempts = attempts == null ? new InMemoryAuthAttemptStore() : attempts;
    }

    public void register(AuthFlow flow) {
        flows.put(flow.id(), flow);
    }

    public AuthFlow flow(String id) {
        return flows.get(id);
    }

    public AuthAttemptStore attempts() { return attempts; }

    /** 阶段 1+2：准备并产出挑战。返回 attemptId 供后续 resume。 */
    public Prepared prepared(String flowId, MucpUrl url, Principal principal, FlowOptions options)
            throws MucpException {
        AuthFlow flow = requireFlow(flowId);
        PreparedAuth auth = flow.prepare(url, principal, options);
        AuthAttempt attempt = AuthAttempt.create(flowId, auth.state(), auth.endpointKey(),
                auth.expiresAt() > 0 ? auth.expiresAt() - auth.createdAt() : 0L);
        attempts.save(attempt);
        AuthChallenge challenge = flow.challenge(auth);
        return new Prepared(attempt, challenge, auth);
    }

    /**
     * 阶段 3：一次性执行完整认证（无挑战场景，如 CAS 自动化、v1 单步流）。
     *
     * <p>为单步流提供直通路径，不落 attempt；为多步流（CAS）先注入端点与凭证再走 verify。</p>
     */
    public AuthOutcome verifyDirect(String flowId, Prepared prepared,
                                    String username, String secret) throws MucpException {
        AuthFlow flow = requireFlow(flowId);
        // 单步流（v1 兼容）：无挂起态，直接调策略的 verifyDirect
        if (!flow.resumable()) {
            AuthOutcome direct = flow.verifyDirect(prepared.auth);
            if (direct.success()) {
                cache(direct.context());
            }
            return direct;
        }
        // 多步流（CAS）：填充端点与凭证到 attempt，再走状态机 verify
        AuthAttempt attempt = prepared.attempt;
        Map<String, String> data = new LinkedHashMap<String, String>(attempt.data());
        if (prepared.auth != null && prepared.auth.options() != null) {
            String loginUrl = prepared.auth.options().get("loginUrl");
            String serviceUrl = prepared.auth.options().get("serviceUrl");
            if (loginUrl != null) {
                data.put("cas.loginUrl", loginUrl);
            }
            if (serviceUrl != null) {
                data.put("cas.serviceUrl", serviceUrl);
            }
        }
        if (username != null) {
            data.put("cred.username", username);
            data.put("cred.secret", secret);
            data.put("principal.name", username);
        }
        AuthAttempt filled = attempt.with(attempt.phase(), null, data);
        attempts.save(filled);
        AuthOutcome outcome = flow.verify(filled, AuthAnswer.of(attempt.attemptId(), null));
        if (outcome.success()) {
            cache(outcome.context());
        }
        return outcome;
    }

    /** 阶段 3（resume）：携带挑战应答继续。attempt 被原子消费，防重放。 */
    public AuthOutcome resume(String attemptId, AuthAnswer answer) throws MucpException {
        if (answer == null || !attemptId.equals(answer.attemptId())) {
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_ATTEMPT_REPLAY, "attemptId 不匹配");
        }
        AuthAttempt attempt = attempts.take(attemptId);
        if (attempt == null) {
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_ATTEMPT_REPLAY, "attempt 不存在或已消费");
        }
        AuthFlow flow = requireFlow(attempt.flowId());
        if (attempt.state() != null && answer.state() != null
                && !attempt.state().equals(answer.state())) {
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_ATTEMPT_REPLAY, "state 校验失败");
        }
        AuthOutcome outcome = flow.verify(attempt, answer);
        if (outcome.success()) {
            cache(outcome.context());
        }
        return outcome;
    }

    /** 续期：刷新后回填 context 仓库，所有 Lease 立即可见。 */
    public SecurityContext refresh(String contextRef) throws MucpException {
        SecurityContext old = contexts.get(contextRef);
        if (old == null) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED, "context 不存在: " + contextRef);
        }
        AuthFlow flow = requireFlow(old.flowId());
        SecurityContext fresh = flow.refresh(old);
        cache(fresh);
        return fresh;
    }

    public SecurityContext context(String contextRef) {
        return contexts.get(contextRef);
    }

    public void revoke(String contextRef) {
        SecurityContext ctx = contexts.remove(contextRef);
        if (ctx != null) {
            flow(ctx.flowId()).revoke(ctx);
        }
    }

    private AuthFlow requireFlow(String id) throws MucpException {
        AuthFlow flow = flows.get(id);
        if (flow == null) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED, "未注册的认证流: " + id);
        }
        return flow;
    }

    private void cache(SecurityContext ctx) {
        contexts.put(ctx.contextRef(), ctx);
    }

    /** prepared 三元组：挂起态 + 挑战 + 准备输入。 */
    public static final class Prepared {
        public final AuthAttempt attempt;
        public final AuthChallenge challenge;
        public final PreparedAuth auth;

        public Prepared(AuthAttempt attempt, AuthChallenge challenge, PreparedAuth auth) {
            this.attempt = attempt;
            this.challenge = challenge;
            this.auth = auth;
        }

        public String attemptId() { return attempt.attemptId(); }
        public boolean needsUser() { return challenge != null && challenge.requiresUser(); }
        public Map<String, String> describe() {
            Map<String, String> m = new LinkedHashMap<String, String>();
            m.put("attemptId", attemptId());
            m.put("challengeType", challenge == null ? "NONE" : challenge.type().name());
            m.put("instruction", challenge == null ? null : challenge.instruction());
            return Collections.unmodifiableMap(m);
        }
    }
}
