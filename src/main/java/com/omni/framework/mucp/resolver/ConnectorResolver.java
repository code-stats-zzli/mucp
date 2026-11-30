package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.SystemDescriptor;

import java.util.Collection;

/** 按 systemType / protocol / 显式 connector 解析出唯一连接器清单。 */
public class ConnectorResolver {

    private final ConnectorRegistry registry;
    private final ConnectorDownloader downloader;

    public ConnectorResolver(ConnectorRegistry registry, ConnectorDownloader downloader) {
        this.registry = registry;
        this.downloader = downloader;
    }

    public ConnectorManifest resolve(SystemDescriptor descriptor) throws MucpException {
        if (descriptor == null) {
            throw new MucpException(MucpErrorCode.MUCP_PROTOCOL_UNKNOWN, "SystemDescriptor 为空");
        }

        if (descriptor.getConnector() != null && !descriptor.getConnector().trim().isEmpty()) {
            return downloader.download(descriptor.getConnector());
        }

        Collection<MucpConnector> candidates = null;
        if (descriptor.getSystemType() != null) {
            candidates = registry.findBySystemType(descriptor.getSystemType());
        }
        if ((candidates == null || candidates.isEmpty()) && descriptor.getProtocol() != null) {
            candidates = registry.findByProtocol(descriptor.getProtocol());
        }
        if (candidates == null || candidates.isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_PROTOCOL_UNKNOWN,
                    "无法为 systemType=" + descriptor.getSystemType()
                            + " protocol=" + descriptor.getProtocol() + " 找到连接器；请人工指定");
        }

        MucpConnector first = candidates.iterator().next();
        return downloader.download(first.id());
    }
}
