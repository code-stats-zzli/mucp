package com.omni.framework.mucp;

import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.CapabilityHandoff;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.message.SystemDescriptor;

import java.util.ArrayList;
import java.util.List;

/** 一次 mucp.connect 请求的完整结果，trace 按协议阶段记录控制面消息。 */
public class MucpResult {

    private String requestId;
    private SystemDescriptor descriptor;
    private ConnectorManifest manifest;
    private AuthResult authResult;
    private CapabilityHint capabilityHint;
    private MucpSession session;
    private CapabilityHandoff handoff;
    private final List<String> trace = new ArrayList<String>();
    private long elapsedMs;

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public SystemDescriptor getDescriptor() {
        return descriptor;
    }

    public void setDescriptor(SystemDescriptor descriptor) {
        this.descriptor = descriptor;
    }

    public ConnectorManifest getManifest() {
        return manifest;
    }

    public void setManifest(ConnectorManifest manifest) {
        this.manifest = manifest;
    }

    public AuthResult getAuthResult() {
        return authResult;
    }

    public void setAuthResult(AuthResult authResult) {
        this.authResult = authResult;
    }

    public CapabilityHint getCapabilityHint() {
        return capabilityHint;
    }

    public void setCapabilityHint(CapabilityHint capabilityHint) {
        this.capabilityHint = capabilityHint;
    }

    public MucpSession getSession() {
        return session;
    }

    public void setSession(MucpSession session) {
        this.session = session;
    }

    public CapabilityHandoff getHandoff() {
        return handoff;
    }

    public void setHandoff(CapabilityHandoff handoff) {
        this.handoff = handoff;
    }

    public List<String> getTrace() {
        return trace;
    }

    public long getElapsedMs() {
        return elapsedMs;
    }

    public void setElapsedMs(long elapsedMs) {
        this.elapsedMs = elapsedMs;
    }
}
