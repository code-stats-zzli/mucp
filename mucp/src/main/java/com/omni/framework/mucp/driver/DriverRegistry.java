package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.resolver.ConnectorRegistry;

import java.util.Collection;

/** 驱动注册表：ConnectorRegistry 的驱动化扩展，支持版本与来源查询。 */
public interface DriverRegistry extends ConnectorRegistry {

    /** 配置指定的驱动描述（含覆盖信息），按 id 索引。 */
    Collection<DriverDescriptor> descriptors();

    /** 按 id 取驱动描述。 */
    DriverDescriptor descriptor(String id);

    /** 按 systemType 选择最优驱动（显式 &gt; priority &gt; version &gt; 内置兜底）。 */
    DriverDescriptor best(String systemType);

    /** 授权策略 id：驱动描述可指定，未指定返回默认策略。 */
    String authStrategyFor(String connectorId);

    /**
     * 运行期注册驱动（Spring Bean / 程序化扩展使用）。
     * 同 id 覆盖；选择顺序仍由 priority / version / 内置兜底决定。
     */
    void register(DriverDescriptor descriptor);
}
