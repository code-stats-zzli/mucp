package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 认证上下文：主架构唯一的认证产物，活对象，可被多条连接/Lease 共享。
 *
 * <p>它是 {@link AuthFlow} 五阶段成功后交付给连接的唯一授权对象。连接持有它、
 * 连接器消费它——续期闭环（401 重登、令牌刷新、CAS 重导）全部收在本对象内，
 * 连接器不需要认识任何域特有句柄（WebSession / JSch / Store）。</p>
 *
 * <p><b>一次认证，五部分同行</b>：</p>
 * <ul>
 *   <li>{@link #state()}：当前授权态（实时读句柄，续期后立刻可见）；</li>
 *   <li>{@link #carrier()}：值放哪里，来自策略，缺省按方案查表；</li>
 *   <li>{@link #mode()}：这一步怎么跑完的（登录 / 原生内认证 / 无认证）；</li>
 *   <li>{@link #principal()} + 内部凭证：身份与续期输入；</li>
 *   <li>内部读源/回填出口：把活状态接到句柄上。</li>
 * </ul>
 *
 * <p>凭证只用于内部续期，没有 getter，也不会出现在 {@link #describe()} 里。
 * 明文不进日志、不进会话审计。</p>
 */
public final class SecurityContext {

    private static final SecurityContext NONE = new SecurityContext(
            null, "none", null, AuthState.none(), null, false, 0L,
            null, AuthMode.NONE, null, null, null, null, null);

    private final String contextRef;
    private final String flowId;
    private final Principal principal;
    private final AuthState state;
    private final Map<String, String> claims;
    private final boolean refreshable;
    private final long expiresAt;
    private final long createdAt;

    // 续期闭环：携带方式、模式、单步策略及其建连输入、活状态读写口
    private final AuthCarrier carrier;
    private final AuthMode mode;
    private final AuthStrategy strategy;
    private final MucpUrl url;
    private final Credential credential;
    private final Supplier<AuthState> stateSource;
    private final Consumer<AuthState> stateSink;

    public SecurityContext(String contextRef, String flowId, Principal principal, AuthState state,
                           Map<String, String> claims, boolean refreshable, long expiresAt) {
        this(contextRef, flowId, principal, state, claims, refreshable, expiresAt,
                null, null, null, null, null, null, null);
    }

    /**
     * 完整构造：状态机产物 + 续期闭环输入。由 AuthFlow 在认证成功时装配，
     * 建连期是唯一同时持有 URL、凭证、授权态与句柄的地方。
     */
    public SecurityContext(String contextRef, String flowId, Principal principal, AuthState state,
                           Map<String, String> claims, boolean refreshable, long expiresAt,
                           AuthCarrier carrier, AuthMode mode, AuthStrategy strategy,
                           MucpUrl url, Credential credential,
                           Supplier<AuthState> stateSource, Consumer<AuthState> stateSink) {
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
        this.carrier = carrier == null ? AuthCarrier.byScheme() : carrier;
        this.mode = mode == null ? AuthMode.LOGIN : mode;
        this.strategy = strategy;
        this.url = url;
        this.credential = credential;
        this.stateSource = stateSource;
        this.stateSink = stateSink;
    }

    /** 无认证：建连即认证，永远不为 null。 */
    public static SecurityContext none() {
        return NONE;
    }

    /** 原生建连已认证：只登记结果，不产生可填充的请求头。 */
    public static SecurityContext embedded(AuthState state) {
        return new SecurityContext(null, "embedded", null, state, null, false, 0L,
                null, AuthMode.EMBEDDED, null, null, null, null, null);
    }

    /** 单步认证产物：带策略、URL、凭证与携带方式，供续期闭环使用。 */
    public static SecurityContext login(String flowId, Principal principal, AuthState state,
                                        AuthCarrier carrier, AuthStrategy strategy,
                                        MucpUrl url, Credential credential) {
        return new SecurityContext(null, flowId, principal, state, null, strategy != null, 0L,
                carrier, AuthMode.LOGIN, strategy, url, credential, null, null);
    }

    /** 从授权态与策略构造：轻量登录上下文，无跨请求挂起态。 */
    public static SecurityContext login(AuthState state, AuthStrategy strategy) {
        return login(state, strategy, null, null);
    }

    /** 从授权态与策略构造完整登录上下文：带续期所需的 URL 与凭证。 */
    public static SecurityContext login(AuthState state, AuthStrategy strategy,
                                        MucpUrl url, Credential credential) {
        String id = strategy == null ? "login" : strategy.id();
        return new SecurityContext(null, id, null, state, null, strategy != null, 0L,
                strategy == null ? null : strategy.carrier(), AuthMode.LOGIN,
                strategy, url, credential, null, null);
    }

    /** 状态机通用产物（多步流，如 CAS）：claims 与 refreshable 由流决定。 */
    public static SecurityContext of(String flowId, Principal principal, AuthState state,
                                     Map<String, String> claims, boolean refreshable) {
        return new SecurityContext(null, flowId, principal, state, claims, refreshable, 0L);
    }

    /**
     * 接上实时读源与回填出口，得到一个"活"的认证上下文。
     *
     * <p>驱动 adopt 钩子调用：句柄负责保管状态，上下文负责读写与续期。
     * 返回新对象而不是改造自身，因为同一份认证结果可能挂到不同句柄上。</p>
     */
    public SecurityContext with(Supplier<AuthState> source, Consumer<AuthState> sink) {
        return new SecurityContext(contextRef, flowId, principal, state, claims, refreshable,
                expiresAt, carrier, mode, strategy, url, credential, source, sink);
    }

    /** 当前授权态：每次读句柄，续期后立刻可见。 */
    public AuthState state() {
        return stateSource == null ? state : stateSource.get();
    }

    /** 建连时的初始态：句柄初始化（如 Cookie 入容器）用，避免读到尚未写入的句柄。 */
    public AuthState snapshot() { return state; }

    public String contextRef() { return contextRef; }
    public String flowId() { return flowId; }
    public Principal principal() { return principal; }
    public Map<String, String> claims() { return claims; }
    public boolean refreshable() { return refreshable; }
    public long expiresAt() { return expiresAt; }
    public long createdAt() { return createdAt; }

    public AuthCarrier carrier() { return carrier; }
    public AuthMode mode() { return mode; }

    /** 单步流的底层策略；多步流（CAS）为 null。 */
    public AuthStrategy strategy() { return strategy; }

    /** 能否续期：有策略且有建连 URL 才算（单步流）。 */
    public boolean renewable() {
        return strategy != null && url != null;
    }

    /**
     * 续期一次：单步流调策略重取授权态，写回句柄并返回新值；
     * 多步流不可就地续期时原值返回。所有连接器都可无条件调用。
     */
    public AuthState renew() throws MucpException {
        AuthStrategy current = strategy;
        if (current == null || url == null) {
            return state();
        }
        AuthState now = state();
        AuthState next = current.renew(url, credential, now);
        if (next == null) {
            return now;
        }
        Consumer<AuthState> sink = stateSink;
        if (sink != null) {
            sink.accept(next);
        }
        return next;
    }

    /** 把授权态写进请求；没有可填充的值时是空操作。 */
    public void carry(AuthRequest request) throws MucpException {
        carrier.carry(request, state());
    }

    public boolean expiring() {
        AuthState s = state();
        return s.expired() || (expiresAt > 0
                && System.currentTimeMillis() >= expiresAt - 30_000L);
    }

    /** 安全的日志描述：只输出引用、流与方案，不输出值本身，也不输出凭证。 */
    public String describe() {
        return mode + "/" + flowId + "/" + state().describe();
    }

    @Override
    public String toString() { return describe(); }
}
