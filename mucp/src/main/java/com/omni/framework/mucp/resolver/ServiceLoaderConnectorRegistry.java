package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.connector.MucpConnector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * 基于 JDK ServiceLoader 的注册表：新增连接器只需新增实现类并在
 * META-INF/services 中登记，无需改动 Runtime 代码。
 */
public class ServiceLoaderConnectorRegistry implements ConnectorRegistry {

    private final Map<String, MucpConnector> connectors = new LinkedHashMap<String, MucpConnector>();

    public ServiceLoaderConnectorRegistry() {
        ServiceLoader<MucpConnector> loader = ServiceLoader.load(MucpConnector.class);
        for (MucpConnector connector : loader) {
            connectors.put(connector.id(), connector);
        }
    }

    @Override
    public MucpConnector get(String id) {
        return id == null ? null : connectors.get(id);
    }

    @Override
    public Collection<MucpConnector> all() {
        return new ArrayList<MucpConnector>(connectors.values());
    }

    @Override
    public Collection<MucpConnector> findBySystemType(String systemType) {
        List<MucpConnector> result = new ArrayList<MucpConnector>();
        if (systemType == null) {
            return result;
        }
        for (MucpConnector connector : connectors.values()) {
            if (connector.systemTypes().contains(systemType)) {
                result.add(connector);
            }
        }
        return result;
    }

    @Override
    public Collection<MucpConnector> findByProtocol(String protocol) {
        List<MucpConnector> result = new ArrayList<MucpConnector>();
        if (protocol == null) {
            return result;
        }
        for (MucpConnector connector : connectors.values()) {
            if (connector.protocols().contains(protocol)) {
                result.add(connector);
            }
        }
        return result;
    }

    @Override
    public void register(MucpConnector connector) {
        if (connector != null && connector.id() != null) {
            connectors.put(connector.id(), connector);
        }
    }
}
