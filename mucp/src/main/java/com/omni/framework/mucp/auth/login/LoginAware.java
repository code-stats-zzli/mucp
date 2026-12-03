package com.omni.framework.mucp.auth.login;

import com.omni.framework.mucp.auth.strategy.AuthStrategy;

/**
 * 携带登录信息的原生句柄：登录结果就存在句柄里，不再另造传输对象。
 *
 * <p>连接构造时从句柄读一次授权方案与令牌引用，之后只读。
 * 策略也一起存：连接器调用能力时要按它 {@code fill} 授权对象。</p>
 */
public interface LoginAware {

    /** 授权对象；未登录时为 {@code null} 或 {@link LoginInfo#none()}。 */
    LoginInfo loginInfo();

    /** 本次登录用的策略；建连即认证（不需要登录）时为 {@code null}。 */
    AuthStrategy authStrategy();
}
