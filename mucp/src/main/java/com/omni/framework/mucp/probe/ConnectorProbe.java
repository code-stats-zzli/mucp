package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.error.MucpException;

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
        if (request.hasCandidates()) {
            return request.accepts(connector.id());
        }
        // 连接器只为自己说话：已归属的端点由该连接器确认协议；未归属（无连接器）时才允许广播
        String resolved = request.facts() == null ? null : request.facts().getConnectorId();
        return resolved == null || resolved.trim().isEmpty() || connector.id().equals(resolved);
    }

    @Override
    public ProbeVerdict probe(ProbeRequest request) throws MucpException {
        long started = System.currentTimeMillis();
        ProbeVerdict verdict = connector.probe(request.facts());
        if (verdict == null) {
            return null;
        }
        verdict.setProbeId(id());
        verdict.setConnectorId(connector.id());
        verdict.setElapsedMs(System.currentTimeMillis() - started);
        if (verdict.getEvidence() == null || verdict.getEvidence().trim().isEmpty()) {
            // 没有证据的自述不能压过抓到的真实横幅：降权，避免"常量 90"把型号判错
            verdict.setConfidence(Math.min(verdict.getConfidence(), 60));
            verdict.setEvidence("self-report");
        }
        return verdict;
    }
}
