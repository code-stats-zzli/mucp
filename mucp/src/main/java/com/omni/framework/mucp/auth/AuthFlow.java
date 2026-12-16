package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 认证协议状态机：把"一次 login"升级为可挂起、可跨请求、可多步的协议。
 *
 * <p>单步策略（form-cookie / basic / token 等）由 StrategyAuthFlow 承载，
 * 多步交互（CAS / 验证码 / 重定向）由本接口的可恢复实现承载。
 *
 * <p>五阶段并非每个 flow 都要做事：{@link #challenge(PreparedAuth)} 返回
 * {@link AuthChallenge#none()} 即退化为单步流。</p>
 */
public interface AuthFlow {

    /** 唯一 id，对应 URL 的 {@code ?auth=} 值。 */
    String id();

    /** 阶段 1：准备。生成 state/nonce，决定是否需要挑战。不发外部请求。 */
    PreparedAuth prepare(MucpUrl url, Principal principal, FlowOptions options) throws MucpException;

    /** 阶段 2：产出挑战。无挑战返回 {@link AuthChallenge#none()}。 */
    AuthChallenge challenge(PreparedAuth prepared) throws MucpException;

    /** 阶段 3：校验应答，成功产出 SecurityContext / 需要下一轮 / 失败。 */
    AuthOutcome verify(AuthAttempt attempt, AuthAnswer answer) throws MucpException;

    /**
     * 无 attempt 的直通校验（单步流专用）。默认委托 {@link #verify} 并传空 attempt；
     * 单步流覆写本方法以直接调老 login。
     */
    default AuthOutcome verifyDirect(PreparedAuth prepared) throws MucpException {
        AuthAttempt empty = AuthAttempt.create(id(), prepared.state(), prepared.endpointKey(), 0L);
        return verify(empty, null);
    }

    /** 阶段 4：续期。默认抛"不可续期"。 */
    default SecurityContext refresh(SecurityContext expired) throws MucpException {
        throw new MucpException(com.omni.framework.mucp.error.MucpErrorCode.MUCP_AUTH_FAILED,
                "认证流 " + id() + " 不支持续期");
    }

    /** 阶段 5：撤销（登出）。默认 no-op。 */
    default void revoke(SecurityContext context) { }

    /** 是否可挂起恢复（多轮）。单步流返回 false。 */
    default boolean resumable() { return false; }
}
