package com.omni.framework.mucp.message;

import java.util.Collections;
import java.util.Map;

/**
 * mucp.capability.invocation：用已认证会话执行一次能力后的结果。
 *
 * <p>控制面（connect）只负责建立会话并移交能力入口；本消息属于数据面，
 * 携带能力名、执行结果和耗时。凭证与令牌原文一律不进入本消息。</p>
 */
public class CapabilityInvocation extends MucpMessage {

    private String sessionId;
    private String connectorId;
    private String capability;
    private boolean success;
    private Object data;
    private String error;
    private long elapsedMs;

    public CapabilityInvocation() {
        super("mucp.capability.invocation");
    }

    public CapabilityInvocation(String sessionId, String connectorId, String capability) {
        this();
        this.sessionId = sessionId;
        this.connectorId = connectorId;
        this.capability = capability;
        this.success = true;
        this.data = Collections.emptyMap();
    }

    public static CapabilityInvocation ok(String capability, Object data) {
        CapabilityInvocation invocation = new CapabilityInvocation(null, null, capability);
        invocation.setData(data == null ? Collections.emptyMap() : data);
        return invocation;
    }

    public static CapabilityInvocation fail(String capability, String error) {
        CapabilityInvocation invocation = new CapabilityInvocation(null, null, capability);
        invocation.setSuccess(false);
        invocation.setError(error);
        return invocation;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public String getConnectorId() {
        return connectorId;
    }

    public void setConnectorId(String connectorId) {
        this.connectorId = connectorId;
    }

    public String getCapability() {
        return capability;
    }

    public void setCapability(String capability) {
        this.capability = capability;
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public Object getData() {
        return data;
    }

    public void setData(Object data) {
        this.data = data;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public long getElapsedMs() {
        return elapsedMs;
    }

    public void setElapsedMs(long elapsedMs) {
        this.elapsedMs = elapsedMs;
    }
}
