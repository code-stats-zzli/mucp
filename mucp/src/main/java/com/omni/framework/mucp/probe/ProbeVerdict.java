package com.omni.framework.mucp.probe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 探测结论：一次探测"看到了什么"，以及对端点归属的 patch 建议。
 *
 * <p>与旧 {@code SystemDescriptor} 的区别只有一条，但很关键：<b>null 表示不表态</b>。
 * 探测器只填它真的看到的字段，没看到的留空；合并规则由
 * {@code EndpointFacts.merge(verdict, catalog)} 统一执行，探测自己不做归属决定。</p>
 *
 * <p>{@link #isRecognized()} 显式区分"跑过但没认出来"与"没跑"：前者置信度为 0，
 * 后者根本不会有结论对象。证据（{@link #getEvidence()}）只用于诊断，不进 URL。</p>
 */
public final class ProbeVerdict {

    /** 置信度达到该值才允许改判端点归属。 */
    public static final int ADOPT_CONFIDENCE = 70;

    /** 置信度达到该值才允许补充版本 / 首页等弱信息。 */
    public static final int PATCH_CONFIDENCE = 30;

    private String probeId;
    private String connectorId;
    private String systemKey;
    private String version;
    private String protocol;
    private String homeUrl;
    private int confidence;
    private boolean recognized;
    private boolean needsCredential;
    private String evidence;
    private long elapsedMs;
    private final List<String> capabilityHint = new ArrayList<String>();

    public ProbeVerdict() {
    }

    public ProbeVerdict(String probeId, String connectorId, String systemKey, String protocol,
                        int confidence) {
        this.probeId = probeId;
        this.connectorId = connectorId;
        this.systemKey = systemKey;
        this.protocol = protocol;
        this.confidence = confidence;
        this.recognized = systemKey != null && !systemKey.trim().isEmpty()
                && !"unknown".equalsIgnoreCase(systemKey);
    }

    /** 未识别出任何已知系统：只证明端点可达，不参与归属判定。 */
    public static ProbeVerdict unknown(String probeId) {
        ProbeVerdict verdict = new ProbeVerdict();
        verdict.probeId = probeId;
        verdict.systemKey = "unknown";
        verdict.confidence = 0;
        verdict.recognized = false;
        verdict.needsCredential = true;
        return verdict;
    }

    /**
     * 合并另一次探测的结论：已有值优先，空的用对方补；置信度取高者，证据与能力线索累加。
     *
     * <p>同一端点常被多个探测器看到（TCP 拍横幅、连接器自述、用户自定义指纹）。
     * 合并而非覆盖，才不会因为后跑的探测器信息少而丢掉先前的结论。</p>
     */
    public ProbeVerdict merge(ProbeVerdict other) {
        if (other == null) {
            return this;
        }
        connectorId = prefer(connectorId, other.connectorId);
        systemKey = prefer(systemKey, other.systemKey);
        version = prefer(version, other.version);
        protocol = prefer(protocol, other.protocol);
        homeUrl = prefer(homeUrl, other.homeUrl);
        if (!recognized) {
            recognized = other.recognized;
        }
        if (!needsCredential) {
            needsCredential = other.needsCredential;
        }
        if (other.confidence > confidence) {
            confidence = other.confidence;
        }
        if (other.elapsedMs > elapsedMs) {
            elapsedMs = other.elapsedMs;
        }
        probeId = prefer(probeId, other.probeId);
        evidence = join(evidence, other.evidence);
        for (String capability : other.capabilityHint) {
            if (capability != null && !capabilityHint.contains(capability)) {
                capabilityHint.add(capability);
            }
        }
        return this;
    }

    public boolean isRecognized() {
        return recognized;
    }

    public boolean confidentAt(int threshold) {
        return confidence >= threshold;
    }

    /** 证据可追加，不覆盖：诊断时能看到每个探测器各说了什么。 */
    public void addEvidence(String text) {
        evidence = join(evidence, text);
    }

    private static String prefer(String current, String candidate) {
        return current == null || current.trim().isEmpty() ? candidate : current;
    }

    private static String join(String current, String candidate) {
        if (candidate == null || candidate.trim().isEmpty()) {
            return current;
        }
        if (current == null || current.trim().isEmpty()) {
            return candidate;
        }
        return current.contains(candidate) ? current : current + " | " + candidate;
    }

    public String getProbeId() { return probeId; }
    public void setProbeId(String probeId) { this.probeId = probeId; }

    public String getConnectorId() { return connectorId; }
    public void setConnectorId(String connectorId) { this.connectorId = connectorId; }

    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) {
        this.systemKey = systemKey;
        if (systemKey != null && !systemKey.trim().isEmpty()
                && !"unknown".equalsIgnoreCase(systemKey)) {
            this.recognized = true;
        }
    }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getProtocol() { return protocol; }
    public void setProtocol(String protocol) { this.protocol = protocol; }

    public String getHomeUrl() { return homeUrl; }
    public void setHomeUrl(String homeUrl) { this.homeUrl = homeUrl; }

    public int getConfidence() { return confidence; }
    public void setConfidence(int confidence) { this.confidence = confidence; }

    public void setRecognized(boolean recognized) { this.recognized = recognized; }

    public boolean isNeedsCredential() { return needsCredential; }
    public void setNeedsCredential(boolean needsCredential) { this.needsCredential = needsCredential; }

    public String getEvidence() { return evidence; }
    public void setEvidence(String evidence) { this.evidence = evidence; }

    public long getElapsedMs() { return elapsedMs; }
    public void setElapsedMs(long elapsedMs) { this.elapsedMs = elapsedMs; }

    public List<String> getCapabilityHint() { return Collections.unmodifiableList(capabilityHint); }

    public ProbeVerdict capability(String capability) {
        if (capability != null && !capability.trim().isEmpty() && !capabilityHint.contains(capability)) {
            capabilityHint.add(capability);
        }
        return this;
    }

    @Override
    public String toString() {
        return "ProbeVerdict{" + probeId + ", " + connectorId + "/" + systemKey
                + ", confidence=" + confidence + ", recognized=" + recognized + '}';
    }
}
