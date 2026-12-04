package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpException;

/**
 * 授权上下文：一次建连的授权结果，连接一定持有它（无认证也是值）。
 *
 * <p>三个部分一起旅行，因为它们在同一个时刻产生、在同一个时刻被消费：</p>
 * <ul>
 *   <li>{@link #state()}：值本身（token / cookie / 凭据定位符）；</li>
 *   <li>{@link #carrier()}：值放哪里，来自策略，缺省按方案查表；</li>
 *   <li>{@link #mode()}：这一步是怎么跑完的（登录 / 原生内认证 / 未认证）。</li>
 * </ul>
 *
 * <p>{@link #strategy()} 只用于续期，可能为 {@code null}（建连即认证、mock）。
 * 连接不因为域不同而缺少授权能力——缺的只是"有没有值"，那由
 * {@link AuthState#present()} 表达。</p>
 */
public final class AuthContext {

    private static final AuthContext NONE =
            new AuthContext(AuthState.none(), AuthCarrier.byScheme(), AuthMode.NONE, null);

    private final AuthState state;
    private final AuthCarrier carrier;
    private final AuthMode mode;
    private final AuthStrategy strategy;

    private AuthContext(AuthState state, AuthCarrier carrier, AuthMode mode, AuthStrategy strategy) {
        this.state = state == null ? AuthState.none() : state;
        this.carrier = carrier == null ? AuthCarrier.byScheme() : carrier;
        this.mode = mode == null ? AuthMode.NONE : mode;
        this.strategy = strategy;
    }

    /** 不认证：值与携带方式都取中性值。 */
    public static AuthContext none() {
        return NONE;
    }

    /** 走策略登录得到的上下文；携带方式由策略决定。 */
    public static AuthContext login(AuthState state, AuthStrategy strategy) {
        return new AuthContext(state, strategy == null ? null : strategy.carrier(),
                AuthMode.LOGIN, strategy);
    }

    /** 原生建连已认证：只登记结果，不产生可填充的请求头。 */
    public static AuthContext embedded(AuthState state) {
        return new AuthContext(state, null, AuthMode.EMBEDDED, null);
    }

    public static AuthContext of(AuthState state, AuthCarrier carrier, AuthMode mode, AuthStrategy strategy) {
        return new AuthContext(state, carrier, mode, strategy);
    }

    public AuthState state() {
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

    /** 把授权态写进请求；没有可填充的值时是空操作。 */
    public void carry(AuthRequest request) throws MucpException {
        carrier.carry(request, state);
    }

    /** 安全的描述：不输出值本身。 */
    public String describe() {
        return mode + "/" + state.describe();
    }

    @Override
    public String toString() {
        return describe();
    }
}
