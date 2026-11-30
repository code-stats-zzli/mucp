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

/** 默认探测引擎：人工指定优先 → 端口指纹收窄候选 → 逐连接器 probe 取最高置信度。 */
public class DefaultProbeEngine implements ProbeEngine {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultProbeEngine.class);

    private final ConnectorRegistry registry;
    private final FingerprintTable fingerprints;

    public DefaultProbeEngine(ConnectorRegistry registry) {
        this(registry, FingerprintTable.defaults());
    }

    public DefaultProbeEngine(ConnectorRegistry registry, FingerprintTable fingerprints) {
        this.registry = registry;
        this.fingerprints = fingerprints == null ? FingerprintTable.defaults() : fingerprints;
    }

    /** 当前使用的指纹表，供诊断输出。 */
    public FingerprintTable fingerprints() {
        return fingerprints;
    }

    @Override
    public SystemDescriptor probe(Endpoint endpoint, String preferredConnector, ConnectorConfig config) throws MucpException {
        if (preferredConnector != null && !preferredConnector.trim().isEmpty()) {
            MucpConnector connector = registry.get(preferredConnector.trim());
            if (connector == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "人工指定的连接器不存在: " + preferredConnector);
            }
            return decorate(connector.probe(endpoint, config), connector);
        }

        FingerprintRule matched = fingerprints.match(endpoint.getPort());
        String guessed = matched == null ? null : matched.getSystemType();
        Collection<MucpConnector> candidates = guessed == null
                ? registry.all() : registry.findBySystemType(guessed);

        MucpConnector best = null;
        SystemDescriptor bestDescriptor = null;
        int bestConfidence = -1;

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
