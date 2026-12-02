package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.resolver.ConnectorRegistry;

import java.util.Collection;

/**
 * 驱动注册表：ConnectorRegistry 的驱动化扩展。
 *
 * <p>驱动身份是 {@code className@version}，一个系统类型（web / database / ssh /
 * mail / queue 等）下可注册多个身份，按 priority &gt; version 选举最优。
 * id 只是配置侧的逻辑别名，保留用于向后兼容；当同一 id 有多个版本时，
 * 下列按 id 的查询一律返回优先级最高的那个驱动。</p>
 */
public interface DriverRegistry extends ConnectorRegistry {

    /** 全部已注册驱动身份（含同类型的多个版本）。 */
    Collection<DriverDescriptor> descriptors();

    /** 按逻辑 id 取当前最优驱动描述；同 id 多版本时返回最高优先级。 */
    DriverDescriptor descriptor(String id);

    /** 按物理身份 className@version 精确取驱动描述。 */
    DriverDescriptor descriptorByKey(String key);

    /** 某个系统类型下的全部驱动身份（一对多）。 */
    Collection<DriverDescriptor> descriptorsFor(String systemType);

    /** 按系统类型选择最优驱动（显式 &gt; priority &gt; version &gt; 内置兜底）。 */
    DriverDescriptor best(String systemType);

    /** 授权策略 id：驱动描述可指定，未指定返回默认策略。 */
    String authStrategyFor(String connectorId);

    /** 按物理身份 className@version 取连接器实例。 */
    MucpConnector getByKey(String key);

    /**
     * 运行期注册驱动（Spring Bean / 程序化扩展使用）。
     * 同 className@version 覆盖；同系统类型可并存多个身份。
     */
    void register(DriverDescriptor descriptor);
}
