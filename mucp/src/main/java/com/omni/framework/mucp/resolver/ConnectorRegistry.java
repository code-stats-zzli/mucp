package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.connector.Connector;

import java.util.Collection;

/**
 * 统一连接器注册表：按能力类型持有 web / database / ssh / mail 等连接器。
 * 与 {@code DriverRegistry} 相互独立——连接器定义"能做什么"，驱动负责"怎么连、怎么授权"。
 */
public interface ConnectorRegistry {

    Connector get(String id);

    Collection<Connector> all();

    Collection<Connector> findBySystemType(String systemType);

    Collection<Connector> findByProtocol(String protocol);

    /** 运行期注册/覆盖连接器（Spring Bean 或程序化扩展）。 */
    void register(Connector connector);
}
