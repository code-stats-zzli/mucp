package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 授权上下文：一次建连的完整授权结果，连接一定持有它（无认证也是值）。
 *
 * <p>五个部分一起旅行，因为它们在同一个时刻产生、在同一个时刻被消费：</p>
 * <ul>
 *   <li>{@link #state()}：当前授权态（实时读句柄，续期后立刻可见）；</li>
 *   <li>{@link #carrier()}：值放哪里，来自策略，缺省按方案查表；</li>
 *   <li>{@link #mode()}：这一步是怎么跑完的（登录 / 原生内认证 / 未认证）；</li>
 *   <li>{@link #strategy()} 与内部凭证：续期所需的全部输入；</li>
 *   <li>内部回填出口：续期结果写回哪里（会话句柄）。</li>
 * </ul>
 *
 * <p><b>续期闭环在这里，不在 WebConnector 里。</b>骨架连接器只需要
 * {@code connection.auth().renew()}，不需要认识 {@code WebSession} 或任何域特有句柄。
 * 连接也不因为域不同而缺少续期能力——缺的只是"有没有值"，那由
 * {@link AuthState#present()} 表达。</p>
 *
 * <p>凭证只用于内部续期，没有 getter，也不会出现在 {@link #describe()} 里。</p>
 */
public final class AuthContext {

    private static final AuthContext NONE = new AuthContext(
            AuthState.none(), AuthCarrier.byScheme(), AuthMode.NONE,
            null, null, null, null, null);

    private final AuthState state;
    private final AuthCarrier carrier;
    private final AuthMode mode;
    private final AuthStrategy strategy;
    private final MucpUrl url;
    private final Credential credential;
    private final Supplier<AuthState> stateSource;
    private final Consumer<AuthState> stateSink;

    private AuthContext(AuthState state, AuthCarrier carrier, AuthMode mode, AuthStrategy strategy,
                        MucpUrl url, Credential credential,
                        Supplier<AuthState> stateSource, Consumer<AuthState> stateSink) {
        this.state = state == null ? AuthState.none() : state;
        this.carrier = carrier == null ? AuthCarrier.byScheme() : carrier;
        this.mode = mode == null ? AuthMode.NONE : mode;
        this.strategy = strategy;
        this.url = url;
        this.credential = credential;
        this.stateSource = stateSource;
        this.stateSink = stateSink;
    }

    /** 不认证：值与携带方式都取中性值。 */
    public static AuthContext none() {
        return NONE;
    }

    /** 走策略登录得到的上下文；兼容旧调用点，没有续期输入。 */
    public static AuthContext login(AuthState state, AuthStrategy strategy) {
        return login(state, strategy, null, null);
    }

    /**
     * 完整登录上下文：带上续期所需的 URL 与凭证。
     * 建连时由驱动骨架调用——那是唯一同时持有这四样东西的地方。
     */
    public static AuthContext login(AuthState state, AuthStrategy strategy,
                                    MucpUrl url, Credential credential) {
        return new AuthContext(state, strategy == null ? null : strategy.carrier(),
                AuthMode.LOGIN, strategy, url, credential, null, null);
    }

    /** 原生建连已认证：只登记结果，不产生可填充的请求头。 */
    public static AuthContext embedded(AuthState state) {
        return new AuthContext(state, null, AuthMode.EMBEDDED, null, null, null, null, null);
    }

    /** 兼容旧构造点：显式指定携带方式与模式。 */
    public static AuthContext of(AuthState state, AuthCarrier carrier, AuthMode mode, AuthStrategy strategy) {
        return new AuthContext(state, carrier, mode, strategy, null, null, null, null);
    }

    /**
     * 接上实时读源与回填出口，得到一个"活"的授权上下文。
     *
     * <p>驱动 adopt 钩子调用：句柄负责保管状态，上下文负责读写与续期。
     * 返回新对象而不是改造自身，是因为同一份建连结果可能要挂到不同句柄上。</p>
     */
    public AuthContext with(Supplier<AuthState> source, Consumer<AuthState> sink) {
        return new AuthContext(state, carrier, mode, strategy, url, credential, source, sink);
    }

    /** 当前授权态：每次读句柄，续期后立刻可见。 */
    public AuthState state() {
        return stateSource == null ? state : stateSource.get();
    }

    /** 建连时的初始态：句柄初始化（如 Cookie 入容器）用，避免读到尚未写入的句柄。 */
    public AuthState snapshot() {
        return state;
    }

    public AuthCarrier carrier() {
        return carrier;
    }

    public AuthMode mode() {
        return mode;
    }

    /** 续期用的策略；原生内认证或 mock 时为 {@code null}。 */
    public AuthStrategy strategy() {
        return strategy;
    }

    /** 能否续期：有策略且有建连 URL 才算。 */
    public boolean renewable() {
        return strategy != null && url != null;
    }

    /**
     * 续期一次：调策略重取授权态，写回句柄并返回新值。
     *
     * <p>失败时保留旧值，不抛给调用方之外的层——调用方决定是重试还是如实返回失败。
     * 没有续期输入时原值返回，因此所有连接器都可以无条件调用。</p>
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

    /** 安全的描述：不输出值本身，也不输出凭证。 */
    public String describe() {
        return mode + "/" + state().describe();
    }

    @Override
    public String toString() {
        return describe();
    }
}
