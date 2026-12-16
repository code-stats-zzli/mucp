package com.omni.framework.mucp.v2;

import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.AuthStrategy;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * v1 {@link AuthStrategy} → v2 {@link AuthFlow} 适配器：零挑战、一步 verify。
 *
 * <p>这是"v1 是 v2 特例"的具体落点：{@link #challenge} 恒为 none，
 * {@link #verify} 直接调老 {@code login()}。老驱动、老连接器、老 URL 一行不改。</p>
 */
public final class SingleStepAuthFlow implements AuthFlow {

    private final AuthStrategy legacy;

    public SingleStepAuthFlow(AuthStrategy legacy) {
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
        // 单步流没有跨请求状态，不走 attempt 路径；由 V2Engine 分派到 verifyDirect。
        throw new MucpException(com.omni.framework.mucp.error.MucpErrorCode.MUCP_AUTH_FAILED,
                "单步流请通过 V2Engine.verifyDirect 执行");
    }

    /** 直接执行一步登录（不经过 attempt）——v1 兼容主路径。 */
    @Override
    public AuthOutcome verifyDirect(PreparedAuth prepared) throws MucpException {
        AuthState state = legacy.login(prepared.url(), prepared.principal().credential());
        if (state == null || state.scheme() == com.omni.framework.mucp.auth.AuthScheme.NONE
                && !state.present()) {
            return AuthOutcome.failed(com.omni.framework.mucp.error.MucpErrorCode.MUCP_AUTH_FAILED,
                    "策略 " + id() + " 未产出授权态");
        }
        SecurityContext ctx = SecurityContext.of(id(), prepared.principal(), state, null, false);
        return AuthOutcome.authenticated(ctx);
    }

    @Override
    public SecurityContext refresh(SecurityContext expired) throws MucpException {
        // 单步流的续期沿用 v1 策略的 renew（凭证由调用方从仓库按引用重新解析）
        AuthState renewed = legacy.renew(null, expired.principal().credential(), expired.state());
        return new SecurityContext(expired.contextRef(), id(), expired.principal(), renewed,
                expired.claims(), false, 0L);
    }

    @Override
    public boolean resumable() { return false; }
}
