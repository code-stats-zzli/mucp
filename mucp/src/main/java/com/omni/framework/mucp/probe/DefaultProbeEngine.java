package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;

/**
 * 默认探测引擎：连接器已由目录解析确定时直接探测；未确定时逐个探测取置信度最高。
 *
 * <p>系统类型不再由独立指纹表推断——那是 {@code EndpointResolver} 的职责，
 * 本引擎只做"连上去确认协议"这一步。</p>
 */
public class DefaultProbeEngine implements ProbeEngine {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultProbeEngine.class);

    private final ConnectorRegistry registry;

    public DefaultProbeEngine(ConnectorRegistry registry) {
        this.registry = registry;
    }

    @Override
    public SystemDescriptor probe(Endpoint endpoint, String preferredConnector, ConnectorConfig config)
            throws MucpException {
        if (preferredConnector != null && !preferredConnector.trim().isEmpty()) {
            MucpConnector connector = registry.get(preferredConnector.trim());
            if (connector == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "指定的连接器不存在: " + preferredConnector);
            }
            return decorate(connector.probe(endpoint, config), connector);
        }

        MucpConnector best = null;
        SystemDescriptor bestDescriptor = null;
        int bestConfidence = -1;

        Collection<MucpConnector> candidates = registry.all();
        for (MucpConnector connector : candidates) {
            try {
                SystemDescriptor descriptor = connector.probe(endpoint, config);
                int confidence = descriptor.getConfidence() == null ? 0 : descriptor.getConfidence();
                if (confidence > bestConfidence) {
                    best = connector;
                    bestDescriptor = descriptor;
                    bestConfidence = confidence;
                }
            } catch (MucpException e) {
                LOG.debug("probe skipped connector={} code={} endpoint={}",
                        connector.id(), e.getCode(), endpoint);
            }
        }

        if (bestDescriptor == null) {
            LOG.warn("protocol unrecognized endpoint={}", endpoint);
            SystemDescriptor unknown = new SystemDescriptor("unknown", "unknown", null, 0);
            unknown.setNeedsCredential(true);
            return unknown;
        }
        LOG.info("probe done endpoint={} systemType={} confidence={} connector={}",
                endpoint, bestDescriptor.getSystemType(), bestConfidence, best.id());
        return decorate(bestDescriptor, best);
    }

    private SystemDescriptor decorate(SystemDescriptor descriptor, MucpConnector connector) {
        descriptor.setConnector(connector.id());
        descriptor.setConnectorVersion(connector.manifest().getVersion());
        return descriptor;
    }
}
