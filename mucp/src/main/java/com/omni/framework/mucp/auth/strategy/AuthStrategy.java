package com.omni.framework.mucp.auth.strategy;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 授权策略 SPI：把"如何拿到 token/cookie"从驱动中解耦。
 *
 * <p>内置兜底策略由 DefaultAuthStrategyRegistry 注册；自定义策略实现本接口并在
 * 配置 authStrategies 中以 className 反射加载，端点用 auth 指定策略 id。</p>
 *
 * <p>策略不返回任何授权结果对象：产物（方案 / 令牌引用 / 过期时间）直接写入传入的连接，
 * 调用方拿到的是同一个连接，没有"半授权"的中间态。凭证原文不得写入连接或日志。</p>
 */
public interface AuthStrategy {

    /** 策略 id，如 form-cookie / token-header / basic / imap-password。 */
    String id();

    /** 是否为高风险策略（如明文密码），供审计标记。 */
    default boolean highRisk() {
        return false;
    }

    /** 执行一次授权，把授权态写入连接本身。授权失败直接抛异常。 */
    void authenticate(MucpConnector connection, Credential credential, MucpUrl url)
            throws MucpException;
}
