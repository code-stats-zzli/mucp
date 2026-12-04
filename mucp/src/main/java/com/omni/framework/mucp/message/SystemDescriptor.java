package com.omni.framework.mucp.message;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * mucp.system.descriptor：系统信息交流与协议识别结果。
 *
 * <p>它同时是探测器的输出：除了"是什么系统"，还带判定证据（{@link #getEvidence()}）、
 * 版本与属性（{@link #getAttributes()}）、可扩展的探测实现 id（{@link #getProbeId()}）。
 * 证据与属性不是日志装饰——下游用它解释"为什么判成这个系统"，也用于多探测器结果合并。</p>
 */
public class SystemDescriptor extends MucpMessage {

    private String systemType;
    private String protocol;
    private String connector;
    private String connectorVersion;
    private Integer confidence;
    private List<String> capabilityHint = new ArrayList<String>();
    private String banner;
    private Boolean needsCredential;
    private String homeUrl;
    /** 探测实现 id，如 tcp-fingerprint / connector:web-connector / 用户自定义。 */
    private String probeId;
    /** 判定依据：横幅原文、响应头、端口归属等，供诊断与合并。 */
    private String evidence;
    /** 探测到的附加信息（版本、TLS、握手参数等）。 */
    private Map<String, String> attributes = new LinkedHashMap<String, String>();
    /** 本次探测耗时（毫秒）。 */
    private Long elapsedMs;

    public SystemDescriptor() {
        super("mucp.system.descriptor");
    }

    public SystemDescriptor(String systemType, String protocol, String connector, int confidence) {
        this();
        this.systemType = systemType;
        this.protocol = protocol;
        this.connector = connector;
        this.confidence = confidence;
    }

    /**
     * 合并另一次探测的结论：已有值优先，空的用对方补；置信度取高者，证据与属性累加。
     *
     * <p>同一端点常被多个探测器看到（TCP 抓横幅、连接器自述、用户自定义指纹）。
     * 合并而非覆盖，才不会因为后跑的探测器信息少而丢掉先前的结论。</p>
     */
    public SystemDescriptor merge(SystemDescriptor other) {
        if (other == null) {
            return this;
        }
        systemType = prefer(systemType, other.systemType);
        protocol = prefer(protocol, other.protocol);
        connector = prefer(connector, other.connector);
        connectorVersion = prefer(connectorVersion, other.connectorVersion);
        banner = prefer(banner, other.banner);
        homeUrl = prefer(homeUrl, other.homeUrl);
        if (needsCredential == null) {
            needsCredential = other.needsCredential;
        }
        if (other.confidence != null && (confidence == null || other.confidence > confidence)) {
            confidence = other.confidence;
        }
        if (other.elapsedMs != null && (elapsedMs == null || other.elapsedMs > elapsedMs)) {
            elapsedMs = other.elapsedMs;
        }
        probeId = prefer(probeId, other.probeId);
        evidence = appendEvidence(evidence, other.evidence);
        if (other.capabilityHint != null) {
            for (String capability : other.capabilityHint) {
                if (capability != null && !capabilityHint.contains(capability)) {
                    capabilityHint.add(capability);
                }
            }
        }
        if (other.attributes != null) {
            for (Map.Entry<String, String> entry : other.attributes.entrySet()) {
                if (entry.getKey() != null && !attributes.containsKey(entry.getKey())) {
                    attributes.put(entry.getKey(), entry.getValue());
                }
            }
        }
        return this;
    }

    /** 置信度是否达到"足以改判端点归属"的门槛。 */
    public boolean isConfident(int threshold) {
        return confidence != null && confidence >= threshold;
    }

    /** 是否已识别出具体系统（unknown 表示只确认端口可达）。 */
    public boolean isRecognized() {
        return systemType != null && !systemType.trim().isEmpty()
                && !"unknown".equalsIgnoreCase(systemType);
    }

    private static String prefer(String current, String candidate) {
        return current == null || current.trim().isEmpty() ? candidate : current;
    }

    private static String appendEvidence(String current, String candidate) {
        if (candidate == null || candidate.trim().isEmpty()) {
            return current;
        }
        if (current == null || current.trim().isEmpty()) {
            return candidate;
        }
        if (current.contains(candidate)) {
            return current;
        }
        return current + " | " + candidate;
    }

    public String getSystemType() {
        return systemType;
    }

    public void setSystemType(String systemType) {
        this.systemType = systemType;
    }

    public String getProtocol() {
        return protocol;
    }

    public void setProtocol(String protocol) {
        this.protocol = protocol;
    }

    public String getConnector() {
        return connector;
    }

    public void setConnector(String connector) {
        this.connector = connector;
    }

    public String getConnectorVersion() {
        return connectorVersion;
    }

    public void setConnectorVersion(String connectorVersion) {
        this.connectorVersion = connectorVersion;
    }

    public Integer getConfidence() {
        return confidence;
    }

    public void setConfidence(Integer confidence) {
        this.confidence = confidence;
    }

    public List<String> getCapabilityHint() {
        return capabilityHint;
    }

    public void setCapabilityHint(List<String> capabilityHint) {
        this.capabilityHint = capabilityHint == null ? new ArrayList<String>() : capabilityHint;
    }

    public String getBanner() {
        return banner;
    }

    public void setBanner(String banner) {
        this.banner = banner;
    }

    public Boolean getNeedsCredential() {
        return needsCredential;
    }

    public void setNeedsCredential(Boolean needsCredential) {
        this.needsCredential = needsCredential;
    }

    public String getHomeUrl() {
        return homeUrl;
    }

    public void setHomeUrl(String homeUrl) {
        this.homeUrl = homeUrl;
    }

    public String getProbeId() {
        return probeId;
    }

    public void setProbeId(String probeId) {
        this.probeId = probeId;
    }

    public String getEvidence() {
        return evidence;
    }

    public void setEvidence(String evidence) {
        this.evidence = evidence;
    }

    public Map<String, String> getAttributes() {
        return attributes;
    }

    public void setAttributes(Map<String, String> attributes) {
        this.attributes = attributes == null
                ? new LinkedHashMap<String, String>() : attributes;
    }

    public String attribute(String key) {
        return attributes == null ? null : attributes.get(key);
    }

    public void attribute(String key, String value) {
        if (key != null && value != null) {
            attributes.put(key, value);
        }
    }

    public Long getElapsedMs() {
        return elapsedMs;
    }

    public void setElapsedMs(Long elapsedMs) {
        this.elapsedMs = elapsedMs;
    }
}
