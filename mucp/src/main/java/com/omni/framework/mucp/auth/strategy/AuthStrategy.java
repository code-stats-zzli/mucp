package com.omni.framework.mucp.auth.strategy;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 授权策略 SPI：把"用哪种方案认证"从驱动中解耦。
 *
 * <p>内置兜底策略由 DefaultAuthStrategyRegistry 注册；自定义策略实现本接口并在
 * 配置 authStrategies 中以 className 反射加载，端点用 auth 指定策略 id。</p>
 *
 * <p>策略不接收连接、也不产生授权结果对象：产物直接补全到 {@link MucpUrl} 上
 * （{@code withAuthorized}），驱动建连时从 URL 读取。凭证原文不得写入 URL 或日志。</p>
 */
public interface AuthStrategy {

    /** 策略 id，如 form-cookie / token-header / basic / imap-password。 */
    String id();

    /** 是否为高风险策略（如明文密码），供审计标记。 */
    default boolean highRisk() {
        return false;
    }

    /**
     * 解析一次授权方案，返回补充了授权信息的 URL。授权失败直接抛异常。
     *
     * <p>这一步发生在建连之前，因此实现里只能使用 URL 与凭证，不能依赖原生连接。</p>
     */
    MucpUrl authenticate(MucpUrl url, Credential credential) throws MucpException;
}
