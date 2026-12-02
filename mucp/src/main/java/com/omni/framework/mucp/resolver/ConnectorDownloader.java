package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.ConnectorManifest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 从 Registry 获取连接器分发清单（参考实现内置于 jar，生产可改为远程下载）。 */
public class ConnectorDownloader {

    private static final Logger LOG = LoggerFactory.getLogger(ConnectorDownloader.class);

    private final ConnectorRegistry registry;

    public ConnectorDownloader(ConnectorRegistry registry) {
        this.registry = registry;
    }

    public ConnectorManifest download(String connectorId) throws MucpException {
        MucpConnector connector = registry.get(connectorId);
        if (connector == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "Registry 中未找到连接器: " + connectorId);
        }
        ConnectorManifest manifest = connector.manifest();
        LOG.info("connector resolved id={} version={} protocols={}",
                manifest.getId(), manifest.getVersion(), manifest.getProtocols());
        return manifest;
    }
}
