package com.omni.framework.mucp.probe;

/**
 * 端口指纹规则：把原来硬编码在 PortFingerprint 里的表变成可配置数据。
 *
 * <p>匹配规则：port 精确匹配优先；portMin/portMax 给出区间匹配；
 * bannerContains 提供二次收窄（由探测引擎按需使用）。priority 大者优先。</p>
 */
public class FingerprintRule implements Comparable<FingerprintRule> {

    private String name;
    private Integer port;
    private Integer portMin;
    private Integer portMax;
    private String systemType;
    private String protocol;
    private int confidence = 90;
    private int priority = 0;
    private String bannerContains;

    public FingerprintRule() {
    }

    public FingerprintRule(String name, int port, String systemType, String protocol, int confidence) {
        this.name = name;
        this.port = port;
        this.systemType = systemType;
        this.protocol = protocol;
        this.confidence = confidence;
    }

    /** 该规则是否能匹配给定端口。 */
    public boolean matches(int targetPort) {
        if (port != null) {
            return port == targetPort;
        }
        if (portMin != null && targetPort < portMin) {
            return false;
        }
        if (portMax != null && targetPort > portMax) {
            return false;
        }
        return portMin != null || portMax != null;
    }

    /** 匹配强度：精确端口 > 区间；同强度按 priority、confidence。 */
    public int specificity() {
        return port != null ? 2 : 1;
    }

    public String key() {
        if (name != null && !name.trim().isEmpty()) {
            return name;
        }
        return "port:" + (port != null ? port : (portMin + "-" + portMax));
    }

    @Override
    public int compareTo(FingerprintRule other) {
        int bySpecificity = Integer.compare(other.specificity(), specificity());
        if (bySpecificity != 0) {
            return bySpecificity;
        }
        int byPriority = Integer.compare(other.priority, priority);
        if (byPriority != 0) {
            return byPriority;
        }
        return Integer.compare(other.confidence, confidence);
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getPort() {
        return port;
    }

    public void setPort(Integer port) {
        this.port = port;
    }

    public Integer getPortMin() {
        return portMin;
    }

    public void setPortMin(Integer portMin) {
        this.portMin = portMin;
    }

    public Integer getPortMax() {
        return portMax;
    }

    public void setPortMax(Integer portMax) {
        this.portMax = portMax;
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

    public int getConfidence() {
        return confidence;
    }

    public void setConfidence(int confidence) {
        this.confidence = confidence;
    }

    public int getPriority() {
        return priority;
    }

    public void setPriority(int priority) {
        this.priority = priority;
    }

    public String getBannerContains() {
        return bannerContains;
    }

    public void setBannerContains(String bannerContains) {
        this.bannerContains = bannerContains;
    }
}
