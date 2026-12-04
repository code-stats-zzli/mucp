package com.omni.framework.mucp.auth.support;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.AuthStrategy;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * mock 授权策略：不联网、用固定 Cookie 串冒充登录结果。
 *
 * <p>mock 是授权子系统的一个策略，不是驱动的分支。驱动骨架 {@code authenticate}
 * 保持 final：无论 LIVE 还是 mock，都走同一条"策略 → 授权态 → 句柄 → 上下文"的路，
 * 区别只在于 {@code strategyFor()} 在 mock 时返回本策略。</p>
 *
 * <p>策略本身不接触连接、不接触请求；携带方式仍由 {@link AuthStrategy#carrier()}
 * 给出（默认按 Cookie 方案查表），因此连接器和会话都不需要知道当前是不是 mock。</p>
 */
public final class MockAuthStrategy implements AuthStrategy {

    public static final String ID = "mock";
    public static final MockAuthStrategy INSTANCE = new MockAuthStrategy();

    private static final String MOCK_COOKIE = "mucp-mock-session=1";

    private MockAuthStrategy() {
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public AuthState login(MucpUrl url, Credential credential) {
        String host = url == null || url.getHost() == null ? "mock" : url.getHost();
        return AuthState.of(AuthScheme.COOKIE, MOCK_COOKIE,
                "tokenref://mock/" + host, 0L);
    }

    /** mock 态不会真过期；仍给出续期实现，保证策略契约完整。 */
    @Override
    public AuthState renew(MucpUrl url, Credential credential, AuthState expired) {
        return login(url, credential);
    }
}
