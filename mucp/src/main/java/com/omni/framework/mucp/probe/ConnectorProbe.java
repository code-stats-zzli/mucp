package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.SystemDescriptor;

/**
 * 连接器自述探测器：把 {@link ConnectorSpi#probe} 适配成统一探测器。
 *
 * <p>连接器最清楚自己这一类系统的协议细节（HTTP 头、IMAP 问候、Wire 握手），
 * 因此它的结论置信度高于纯端口推断。它只看候选连接器，不做越权探测。</p>
 */
public final class ConnectorProbe implements Probe {

    private final ConnectorSpi connector;

    public ConnectorProbe(ConnectorSpi connector) {
        this.connector = connector;
    }

    @Override
    public String id() {
        return "connector:" + connector.id();
    }

    @Override
    public int order() {
        return 200;
    }

    @Override
    public boolean supports(ProbeRequest request) {
        return request.accepts(connector.id());
    }

    @Override
    public SystemDescriptor probe(ProbeRequest request) throws MucpException {
        long started = System.currentTimeMillis();
        SystemDescriptor descriptor = connector.probe(request.url());
        if (descriptor == null) {
            return null;
        }
        descriptor.setProbeId(id());
        descriptor.setConnector(connector.id());
        descriptor.setConnectorVersion(connector.manifest() == null
                ? null : connector.manifest().getVersion());
        descriptor.setElapsedMs(System.currentTimeMillis() - started);
        if (descriptor.getNeedsCredential() == null) {
            descriptor.setNeedsCredential(Boolean.TRUE);
        }
        if (descriptor.getEvidence() == null || descriptor.getEvidence().trim().isEmpty()) {
            // 没有证据的自述不能压过抓到的真实横幅：降权，避免"常量 90"把型号判错
            int confidence = descriptor.getConfidence() == null ? 0 : descriptor.getConfidence();
            descriptor.setConfidence(Math.min(confidence, 60));
            descriptor.setEvidence("self-report");
        }
        return descriptor;
    }
}
