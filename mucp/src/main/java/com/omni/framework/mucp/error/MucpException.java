package com.omni.framework.mucp.error;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 类型化 MUCP 异常。
 *
 * <p>安全约束（SPEC-MUCP.md 第 8/9 节）：message 与 detail MUST NOT 包含明文凭证。
 * 构造时只接收凭证引用（credentialRef）等脱敏信息，绝不接收密码/令牌原文。</p>
 */
public class MucpException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final MucpErrorCode code;
    private final boolean retryable;
    private final String requestId;
    private final Map<String, Object> detail;

    public MucpException(MucpErrorCode code, String message) {
        this(code, message, null, null, null);
    }

    public MucpException(MucpErrorCode code, String message, Throwable cause) {
        this(code, message, cause, null, null);
    }

    public MucpException(MucpErrorCode code, String message, Throwable cause, String requestId, Map<String, Object> detail) {
        super(message != null ? message : code.getDefaultMessage(), cause);
        this.code = code;
        this.retryable = code.isRetryable();
        this.requestId = requestId;
        this.detail = detail == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, Object>(detail));
    }

    public MucpErrorCode getCode() {
        return code;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public String getRequestId() {
        return requestId;
    }

    public Map<String, Object> getDetail() {
        return detail;
    }

    /** 输出规范化的 mucp.error 消息体，不泄露堆栈与内部细节。 */
    public Map<String, Object> toErrorEnvelope() {
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("type", "mucp.error");
        envelope.put("requestId", requestId);
        envelope.put("code", code.name());
        envelope.put("message", getMessage());
        envelope.put("retryable", retryable);
        envelope.put("detail", detail);
        return envelope;
    }

    public static MucpException of(MucpErrorCode code, String message, String requestId) {
        return new MucpException(code, message, null, requestId, null);
    }
}
