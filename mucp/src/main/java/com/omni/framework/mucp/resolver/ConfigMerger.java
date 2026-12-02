package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.RuntimeConfig;

import java.util.Map;

/**
 * 配置合并器：把三条配置线归一到运行时视图。
 *
 * <p>新的分层模型：
 * <ul>
 *   <li>{@code family-drivers}：大类驱动，靠 id/class 匹配、无版本、内建兜底；</li>
 *   <li>{@code driver-configs}：公共小类驱动配置（className@version + 底层类），按 id 复用；</li>
 *   <li>{@code endpoints}：只写名字/URL/凭证 + 可选公共配置引用。</li>
 * </ul>
 * 合并动作：
 * <ol>
 *   <li>把 family-drivers 归一成 builtin 覆盖项（有 className 则走 classpath 反射）；</li>
 *   <li>把 driver-configs 归一成按 id 注册的驱动配置；</li>
 *   <li>调用 {@link EndpointResolver#resolveAll(RuntimeConfig)} 补全端点空字段。</li>
 * </ol>
 * 归一后 DriverRegistry 依然只看到统一的 DriverConfig，无需感知分层来源。
 */
public final class ConfigMerger {

    private ConfigMerger() {
    }

    /** 就地合并；返回同一份 config 便于链式调用。 */
    public static RuntimeConfig merge(RuntimeConfig config) {
        if (config == null) {
            return null;
        }
        mergeFamilyDrivers(config);
        mergeDriverConfigs(config);
        EndpointResolver.resolveAll(config);
        return config;
    }

    /** 大类驱动 → DriverConfig；id 即大类驱动 id，无版本概念。 */
    private static void mergeFamilyDrivers(RuntimeConfig config) {
        for (Map.Entry<String, RuntimeConfig.FamilyDriverConfig> entry
                : config.getFamilyDrivers().entrySet()) {
            RuntimeConfig.FamilyDriverConfig family = entry.getValue();
            if (family == null || !family.isEnabled() || family.getId() == null) {
                continue;
            }
            RuntimeConfig.DriverConfig driver = config.getDrivers().get(family.getId());
            if (driver == null) {
                driver = new RuntimeConfig.DriverConfig();
                driver.setId(family.getId());
                config.driversForWrite().put(family.getId(), driver);
            }
            if (family.getClassName() != null && !family.getClassName().trim().isEmpty()) {
                driver.setClassName(family.getClassName());
                driver.setSource("classpath");
            } else {
                driver.setSource("builtin");
            }
            if (family.getConnectorType() != null) {
                driver.setConnectorType(family.getConnectorType());
            }
            if (family.getAuthStrategy() != null) {
                driver.setAuthStrategy(family.getAuthStrategy());
            }
            driver.setPriority(family.getPriority());
        }
    }

    /** 公共驱动配置 → DriverConfig（按 id 注册，供端点引用）。 */
    private static void mergeDriverConfigs(RuntimeConfig config) {
        for (Map.Entry<String, RuntimeConfig.DriverConfig> entry
                : config.getDriverConfigs().entrySet()) {
            RuntimeConfig.DriverConfig shared = entry.getValue();
            if (shared == null || shared.getId() == null) {
                continue;
            }
            if (!config.getDrivers().containsKey(shared.getId())) {
                config.driversForWrite().put(shared.getId(), shared);
            }
        }
    }
}
