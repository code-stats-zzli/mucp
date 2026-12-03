package com.omni.framework.mucp.auth.strategy;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 授权策略 SPI：把"如何拿到 token/cookie"从驱动中解耦。
 *
 * <p>内置兜底策略由 DefaultAuthStrategyRegistry 注册；自定义策略实现本接口并在
 * 配置 authStrategies 中以 className 反射加载，端点用 auth 指定策略 id。</p>
 *
 * <p>策略拿到的是驱动已经建好的原生句柄，可以据此发起一次真正的令牌交换；
 * 凭证原文不得写入结果或日志。</p>
 */
public interface AuthStrategy {

    /** 策略 id，如 form-cookie / token-header / basic / imap-password。 */
    String id();

    /** 是否为高风险策略（如明文密码），供审计标记。 */
    default boolean highRisk() {
        return false;
    }

    /**
     * 执行一次授权，返回 token/cookie 引用。
     */
    AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url,
                            ConnectorConfig config) throws MucpException;
}
