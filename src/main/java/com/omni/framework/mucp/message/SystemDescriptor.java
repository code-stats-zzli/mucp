package com.omni.framework.mucp.message;

import java.util.ArrayList;
import java.util.List;

/** mucp.system.descriptor：系统信息交流与协议识别结果。 */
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
        this.capabilityHint = capabilityHint;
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
}
