package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.connector.MucpConnector;

import java.util.Collection;

/** 连接器注册表（类比 JDBC DriverManager）。 */
public interface ConnectorRegistry {

    MucpConnector get(String id);

    Collection<MucpConnector> all();

    Collection<MucpConnector> findBySystemType(String systemType);

    Collection<MucpConnector> findByProtocol(String protocol);
}
