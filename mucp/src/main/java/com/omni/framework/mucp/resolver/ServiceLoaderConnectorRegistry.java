package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.connector.Connector;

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

    private final Map<String, Connector> connectors = new LinkedHashMap<String, Connector>();
    private final RuntimeOptions runtime;

    public ServiceLoaderConnectorRegistry(RuntimeOptions runtime) {
        this.runtime = runtime;
        ServiceLoader<Connector> loader = ServiceLoader.load(Connector.class);
        for (Connector connector : loader) {
            register(connector);
        }
    }

    @Override
    public Connector get(String id) {
        return id == null ? null : connectors.get(id);
    }

    @Override
    public Collection<Connector> all() {
        return new ArrayList<Connector>(connectors.values());
    }

    @Override
    public Collection<Connector> findBySystemType(String systemType) {
        List<Connector> result = new ArrayList<Connector>();
        if (systemType == null) {
            return result;
        }
        for (Connector connector : connectors.values()) {
            if (connector.systemTypes().contains(systemType)) {
                result.add(connector);
            }
        }
        return result;
    }

    @Override
    public Collection<Connector> findByProtocol(String protocol) {
        List<Connector> result = new ArrayList<Connector>();
        if (protocol == null) {
            return result;
        }
        for (Connector connector : connectors.values()) {
            if (connector.protocols().contains(protocol)) {
                result.add(connector);
            }
        }
        return result;
    }

    @Override
    public void register(Connector connector) {
        if (connector != null && connector.id() != null) {
            connector.configure(runtime);
            connectors.put(connector.id(), connector);
        }
    }
}
