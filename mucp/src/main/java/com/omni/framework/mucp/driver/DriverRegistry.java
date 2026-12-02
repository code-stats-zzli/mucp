package com.omni.framework.mucp.driver;

import java.util.Collection;

/**
 * 驱动注册表： JDBC DriverManager 式的独立注册表，不再兼作连接器仓库。
 *
 * <p>驱动身份是 {@code className@version}；一个连接器类型下可注册多个驱动实现，
 * 按 priority &gt; version 选举最优。id 是配置侧逻辑别名，同一 id 多版本时
 * 按 id 查询返回优先级最高者。</p>
 */
public interface DriverRegistry {

    /** 全部已注册驱动身份（含同类型的多个版本）。 */
    Collection<DriverDescriptor> descriptors();

    /** 按逻辑 id 取当前最优驱动描述。 */
    DriverDescriptor descriptor(String id);

    /** 按物理身份 className@version 精确取驱动描述。 */
    DriverDescriptor descriptorByKey(String key);

    /** 某个连接器类型下的全部驱动身份（一对多）。 */
    Collection<DriverDescriptor> descriptorsForConnector(String connectorType);

    /** 某个系统类型下的全部驱动身份。 */
    Collection<DriverDescriptor> descriptorsForSystemType(String systemType);

    /** 按连接器类型选择最优驱动。 */
    DriverDescriptor bestForConnector(String connectorType);

    /** 按系统类型选择最优驱动。 */
    DriverDescriptor bestForSystemType(String systemType);

    /** 逻辑 id 或物理 key 统一解析。 */
    DriverDescriptor resolve(String ref);

    /** 授权策略 id；驱动描述可指定，未指定返回 null。 */
    String authStrategyFor(String driverRef);

    /** 按逻辑 id 取驱动实例。 */
    MucpDriver get(String id);

    /** 按物理身份 className@version 取驱动实例。 */
    MucpDriver getByKey(String key);

    /** 按统一引用（id 或 key）取驱动实例。 */
    MucpDriver resolveDriver(String ref);

    /** 运行期注册驱动（Spring Bean / 程序化扩展）。同 className@version 覆盖。 */
    void register(DriverDescriptor descriptor);
}
