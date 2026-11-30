package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.SystemDescriptor;

import java.util.List;

/** 连接器通用基类：清单加载、能力线索、幂等关闭。 */
public abstract class AbstractConnector implements MucpConnector {

    private final ConnectorManifest manifest;

    protected AbstractConnector(String manifestId) {
        this.manifest = ManifestLoader.load(manifestId);
    }

    @Override
    public ConnectorManifest manifest() {
        return manifest;
    }

    @Override
    public List<String> protocols() {
        return manifest.getProtocols();
    }

    @Override
    public List<String> systemTypes() {
        return manifest.getSystemTypes();
    }

    @Override
    public void close(Connection connection) {
        if (!(connection instanceof ManagedConnection)) {
            return;
        }
        ManagedConnection managed = (ManagedConnection) connection;
        if (!managed.isOpen()) {
            return;
        }
        try {
            closeNative(managed.detachNativeHandle());
        } finally {
            managed.markClosed();
        }
    }

    /** 释放原生资源，由各连接器实现；无原生资源时留空。 */
    protected abstract void closeNative(Object handle);

    /** mock 探测结果：不产生任何副作用。 */
    protected SystemDescriptor mockDescriptor(String systemType, String protocol, String banner, int confidence) {
        SystemDescriptor descriptor = new SystemDescriptor(systemType, protocol, id(), confidence);
        descriptor.setBanner(banner);
        descriptor.setNeedsCredential(true);
        descriptor.setCapabilityHint(manifest.getCapabilityHint());
        return descriptor;
    }
}
