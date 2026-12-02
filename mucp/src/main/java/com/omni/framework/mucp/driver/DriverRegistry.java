package com.omni.framework.mucp.driver;

import java.util.Collection;

/**
 * 驱动注册表：id → 驱动（无版本、无优先级）。
 *
 * <p>关系是"一个连接器挂多个驱动，其中一个是默认"。绑定关系在驱动定义处写死
 * （类上的 {@code @MucpDriverBinding.connector} 或配置里的 {@code connector}），
 * 本表不提供"按 systemType 选举"这类推断。</p>
 */
public interface DriverRegistry {

    Collection<DriverDescriptor> descriptors();

    DriverDescriptor descriptor(String id);

    /** 按 id 或类名解析；都不命中返回 null。 */
    DriverDescriptor resolve(String ref);

    DriverDescriptor defaultFor(String connectorId);

    Collection<DriverDescriptor> forConnector(String connectorId);

    MucpDriver driver(String id);

    void register(DriverDescriptor descriptor);
}
