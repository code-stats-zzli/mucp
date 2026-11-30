package com.omni.framework.mucp.message;

import java.util.ArrayList;
import java.util.List;

/** mucp.capability.handoff：把已认证会话的能力入口移交 MCP Adapter。 */
public class CapabilityHandoff extends MucpMessage {

    private String sessionId;
    private String capabilitiesEndpoint;
    private String mcpServer;
    private List<String> capabilities = new ArrayList<String>();

    public CapabilityHandoff() {
        super("mucp.capability.handoff");
    }

    public CapabilityHandoff(String sessionId, String capabilitiesEndpoint, String mcpServer, List<String> capabilities) {
        this();
        this.sessionId = sessionId;
        this.capabilitiesEndpoint = capabilitiesEndpoint;
        this.mcpServer = mcpServer;
        this.capabilities = capabilities;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public String getCapabilitiesEndpoint() {
        return capabilitiesEndpoint;
    }

    public void setCapabilitiesEndpoint(String capabilitiesEndpoint) {
        this.capabilitiesEndpoint = capabilitiesEndpoint;
    }

    public String getMcpServer() {
        return mcpServer;
    }

    public void setMcpServer(String mcpServer) {
        this.mcpServer = mcpServer;
    }

    public List<String> getCapabilities() {
        return capabilities;
    }

    public void setCapabilities(List<String> capabilities) {
        this.capabilities = capabilities;
    }
}
