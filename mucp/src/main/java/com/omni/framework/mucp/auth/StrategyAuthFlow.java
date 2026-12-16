package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.AuthStrategy;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 单步认证流：把 {@link AuthStrategy} 扶正为一种 {@link AuthFlow} 实现。
 *
 * <p>单步流是五阶段状态机的退化特例：{@link #challenge} 恒为 none，
 * 不需要跨请求 attempt，{@link #verifyDirect} 一步调策略拿到授权态。
 * form-cookie / token-header / basic / api-key / password 这些"一次登录即认证"
 * 的方案都由本流承载；需要多轮交互（CAS、验证码、重定向）的流自行实现
 * {@link AuthFlow} 并声明 {@link #resumable()}。</p>
 */
public final class StrategyAuthFlow implements AuthFlow {

    private final AuthStrategy legacy;

    public StrategyAuthFlow(AuthStrategy legacy) {
        if (legacy == null) {
            throw new IllegalArgumentException("legacy AuthStrategy 不能为空");
        }
        this.legacy = legacy;
    }

    public AuthStrategy legacy() { return legacy; }

    @Override
    public String id() { return legacy.id(); }

    @Override
    public PreparedAuth prepare(MucpUrl url, Principal principal, FlowOptions options) {
        return PreparedAuth.of(url, principal, legacy.carrier(), null, null,
                url == null ? null : url.getHost(), options == null ? null : options.asMap(), 0L);
    }

    @Override
    public AuthChallenge challenge(PreparedAuth prepared) {
        return AuthChallenge.none();
    }

    @Override
    public AuthOutcome verify(AuthAttempt attempt, AuthAnswer answer) throws MucpException {
        // 单步流没有跨请求状态，不走 attempt 路径；由 AuthEngine 分派到 verifyDirect。
        throw new MucpException(com.omni.framework.mucp.error.MucpErrorCode.MUCP_AUTH_FAILED,
                "单步流请通过 AuthEngine.verifyDirect 执行");
    }

    /** 直接执行一步登录（不经过 attempt）——单步流的认证主路径。 */
    @Override
    public AuthOutcome verifyDirect(PreparedAuth prepared) throws MucpException {
        AuthState state = legacy.login(prepared.url(), prepared.principal().credential());
        if (state == null || state.scheme() == com.omni.framework.mucp.auth.AuthScheme.NONE
                && !state.present()) {
            return AuthOutcome.failed(com.omni.framework.mucp.error.MucpErrorCode.MUCP_AUTH_FAILED,
                    "策略 " + id() + " 未产出授权态");
        }
        SecurityContext ctx = SecurityContext.login(id(), prepared.principal(), state,
                legacy.carrier(), legacy, prepared.url(), prepared.principal().credential());
        return AuthOutcome.authenticated(ctx);
    }

    @Override
    public SecurityContext refresh(SecurityContext expired) throws MucpException {
        // 单步流的续期沿用策略的 renew（凭证由调用方从仓库按引用重新解析）
        AuthState renewed = legacy.renew(null, expired.principal().credential(), expired.state());
        return new SecurityContext(expired.contextRef(), id(), expired.principal(), renewed,
                expired.claims(), false, 0L);
    }

    @Override
    public boolean resumable() { return false; }
}
