package com.omni.framework.mucp.message;

import java.util.ArrayList;
import java.util.List;

/** 能力线索：MUCP 只给入口线索，具体语义由 MCP Adapter 细化。 */
public class CapabilityHint {

    private String systemType;
    private String connector;
    private List<String> capabilities = new ArrayList<String>();
    private List<String> highRiskOperations = new ArrayList<String>();

    public CapabilityHint() {
    }

    public CapabilityHint(String systemType, String connector, List<String> capabilities) {
        this.systemType = systemType;
        this.connector = connector;
        this.capabilities = capabilities;
    }

    public String getSystemType() {
        return systemType;
    }

    public void setSystemType(String systemType) {
        this.systemType = systemType;
    }

    public String getConnector() {
        return connector;
    }

    public void setConnector(String connector) {
        this.connector = connector;
    }

    public List<String> getCapabilities() {
        return capabilities;
    }

    public void setCapabilities(List<String> capabilities) {
        this.capabilities = capabilities;
    }

    public List<String> getHighRiskOperations() {
        return highRiskOperations;
    }

    public void setHighRiskOperations(List<String> highRiskOperations) {
        this.highRiskOperations = highRiskOperations;
    }
}
