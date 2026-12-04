package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.url.MucpUrl;

import java.util.Collection;

/**
 * 授权策略注册表：四层来源叠加，后注册覆盖先注册。
 *
 * <pre>
 *   内置模板默认  &lt;  SPI 文件  &lt;  配置  &lt;  代码 register()
 * </pre>
 *
 * <p>与 JDBC {@code DriverManager} 的优先级一致：内置可用、SPI 可扩展、显式声明最优先。</p>
 */
public interface AuthStrategyRegistry {

    /**
     * 按 id 取策略；未知 id 抛 {@code MUCP_AUTH_FAILED}，不做静默降级。
     *
     * <p>配置层声明的策略在首次取用时实例化，启动期不做反射。</p>
     */
    AuthStrategy get(String id);

    /**
     * 解析链：URL 显式 auth → 域默认 → 无认证。
     *
     * <p>末段是 {@link NoAuth}，不是某个具体策略。</p>
     */
    AuthStrategy resolve(MucpUrl url);

    /** 代码注册，最高优先级。 */
    void register(AuthStrategy strategy);

    /** 基础层注册（内置、连接器域声明），优先级最低，可被配置覆盖。 */
    void registerDefault(AuthStrategy strategy);

    /** 清空配置层缓存：目录替换或配置重载后调用。 */
    void refresh();

    Collection<AuthStrategy> all();
}
