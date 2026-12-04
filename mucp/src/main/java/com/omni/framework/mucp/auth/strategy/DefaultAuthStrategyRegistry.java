package com.omni.framework.mucp.auth.strategy;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 授权策略注册表：内置 5 种兜底 + 配置 className 反射加载自定义策略覆盖。
 */
public class DefaultAuthStrategyRegistry {

    private final Map<String, AuthStrategy> strategies = new LinkedHashMap<String, AuthStrategy>();
    private final MucpConfig config;

    public DefaultAuthStrategyRegistry(MucpConfig config) {
        this.config = config;
        register(DefaultAuthStrategies.FORM_COOKIE);
        register(DefaultAuthStrategies.TOKEN_HEADER);
        register(DefaultAuthStrategies.BASIC);
        register(DefaultAuthStrategies.PASSWORD);
        register(DefaultAuthStrategies.IMAP_PASSWORD);
        loadConfigured();
    }

    private void loadConfigured() {
        for (MucpConfig.AuthStrategyConfig entry : config.getAuthStrategies().values()) {
            if (entry.getId() == null || entry.getClassName() == null) {
                continue;
            }
            try {
                Class<?> clazz = Class.forName(entry.getClassName());
                if (!AuthStrategy.class.isAssignableFrom(clazz)) {
                    throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                            "授权策略类未实现 AuthStrategy: " + entry.getClassName());
                }
                register((AuthStrategy) clazz.getDeclaredConstructor().newInstance());
            } catch (ReflectiveOperationException e) {
                throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                        "授权策略反射加载失败: " + entry.getClassName(), e);
            }
        }
    }

    public void register(AuthStrategy strategy) {
        strategies.put(strategy.id(), strategy);
    }

    public AuthStrategy get(String id) {
        if (id == null || id.trim().isEmpty()) {
            return strategies.get("form-cookie");
        }
        AuthStrategy strategy = strategies.get(id.trim());
        if (strategy == null) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED, "未知授权策略: " + id);
        }
        return strategy;
    }

    /**
     * 按 URL 的 auth 段取策略：这就是"通过唯一 id 取授权对象"的唯一入口。
     * 驱动拿它执行 {@code login}，连接器拿它执行 {@code fill} / {@code renew}。
     */
    public AuthStrategy strategy(com.omni.framework.mucp.url.MucpUrl url) {
        return get(url == null ? null : url.getAuth());
    }

    public Collection<AuthStrategy> all() {
        return Collections.unmodifiableCollection(strategies.values());
    }
}
