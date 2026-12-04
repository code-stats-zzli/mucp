package com.omni.framework.mucp.module;

import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.driver.MucpDriver;

/**
 * 一个类声明一个连接器域：连接器身份 + 驱动实现 + 默认授权策略。
 *
 * <p>为什么按"域"而不是按"驱动"声明：驱动、连接器、默认授权是同一件事的三个面。
 * 分开声明就会出现"驱动注册了但连接器不存在"的启动期错误，而这类错误完全可以避免。</p>
 *
 * <p>型号清单（连接器下有哪些系统、端口、版本段）是<b>数据</b>，来自目录 YAML / 配置中心，
 * 不写进类里——代码只声明"我是谁、我用哪个驱动、我默认怎么登录"。
 * 装配时会先把各模块声明的连接器并入目录，再校验驱动绑定，顺序上保证引用不会悬空。</p>
 *
 * <p>通过 {@code META-INF/services/com.omni.framework.mucp.module.ConnectorModule} 发现。</p>
 */
public interface ConnectorModule {

    /** 连接器 id，如 database-connector；必须与驱动的 {@code @MucpDriverBinding#connector()} 一致。 */
    String connector();

    /** 该域的默认型号；目录里没有默认值时才生效。 */
    default String defaultSystem() {
        return null;
    }

    /** 该域的驱动实现；装配时由注册表注入运行时选项、授权策略与能力层。 */
    MucpDriver driver();

    /** 该域的默认授权策略；返回 null 表示使用内置兜底（按目录 auth 字段取）。 */
    default AuthStrategy auth() {
        return null;
    }
}
