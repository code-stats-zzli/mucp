package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.connector.ConnectorSpi;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * 基于 JDK ServiceLoader 的注册表：新增连接器只需新增实现类并在
 * META-INF/services 中登记，无需改动 Runtime 代码。
 *
 * <p>装配时把同一份 {@link RuntimeOptions} 注入每个连接器：mock 与超时只有一个来源，
 * 不需要在 URL 上传来传去。</p>
 */
public class ServiceLoaderConnectorRegistry implements ConnectorRegistry {

    private final Map<String, ConnectorSpi> connectors = new LinkedHashMap<String, ConnectorSpi>();
    private final RuntimeOptions runtime;

    public ServiceLoaderConnectorRegistry(RuntimeOptions runtime) {
        this.runtime = runtime;
        ServiceLoader<ConnectorSpi> loader = ServiceLoader.load(ConnectorSpi.class);
        for (ConnectorSpi connector : loader) {
            register(connector);
        }
    }

    @Override
    public ConnectorSpi get(String id) {
        return id == null ? null : connectors.get(id);
    }

    @Override
    public Collection<ConnectorSpi> all() {
        return new ArrayList<ConnectorSpi>(connectors.values());
    }

    @Override
    public Collection<ConnectorSpi> findBySystemType(String systemType) {
        List<ConnectorSpi> result = new ArrayList<ConnectorSpi>();
        if (systemType == null) {
            return result;
        }
        for (ConnectorSpi connector : connectors.values()) {
            if (connector.systemTypes().contains(systemType)) {
                result.add(connector);
            }
        }
        return result;
    }

    @Override
    public Collection<ConnectorSpi> findByProtocol(String protocol) {
        List<ConnectorSpi> result = new ArrayList<ConnectorSpi>();
        if (protocol == null) {
            return result;
        }
        for (ConnectorSpi connector : connectors.values()) {
            if (connector.protocols().contains(protocol)) {
                result.add(connector);
            }
        }
        return result;
    }

    @Override
    public void register(ConnectorSpi connector) {
        if (connector != null && connector.id() != null) {
            connector.configure(runtime);
            connectors.put(connector.id(), connector);
        }
    }
}
