package com.omni.framework.mucp.error;

/**
 * MUCP 标准错误码（对齐 docs/SPEC-MUCP.md 第 8 节）。
 */
public enum MucpErrorCode {

    MUCP_URL_INVALID("连接 URL 非法", false),
    MUCP_EP_NOT_REACHABLE("端点不可达", true),
    MUCP_PROTOCOL_UNKNOWN("无法识别协议（可人工指定连接器）", false),
    MUCP_CONNECTOR_NOT_FOUND("未找到连接器", false),
    MUCP_CONNECTOR_INTEGRITY_FAILED("连接器哈希或签名校验失败", false),
    MUCP_AUTH_REQUIRED("需要认证凭证", false),
    MUCP_AUTH_FAILED("认证失败", false),
    MUCP_SESSION_EXPIRED("会话已过期", true),
    MUCP_CAPABILITY_HANDOFF_FAILED("能力移交 MCP 失败", true),
    /** 参考实现扩展：会话有效但连接器不支持所请求的能力。 */
    MUCP_CAPABILITY_NOT_SUPPORTED("连接器不支持该能力", false),
    // ===== v2 认证状态机扩展（不改 v1 现有码）=====
    MUCP_AUTH_CHALLENGE_REQUIRED("需要挑战应答", false),
    MUCP_AUTH_ATTEMPT_EXPIRED("认证挂起态已过期", true),
    MUCP_AUTH_ATTEMPT_REPLAY("认证挂起态重放或 state 不符", false),
    MUCP_AUTH_ATTEMPT_LIMIT("挑战次数超限", false),
    MUCP_AUTH_TOKEN_INVALID("令牌或断言校验失败", false),
    MUCP_AUTH_REFRESH_FAILED("授权续期失败", true),
    // ===== CAS 单点登录扩展 =====
    MUCP_AUTH_CAS_TICKET_MISSING("CAS 回调未携带 ticket", false),
    MUCP_AUTH_CAS_VALIDATE_FAILED("CAS ticket 校验失败", false),
    MUCP_AUTH_CAS_FORM_PARSE_FAILED("CAS 登录页解析失败", false),
    MUCP_AUTH_CAS_CAPTCHA_REQUIRED("CAS 登录需要验证码", false),
    MUCP_AUTH_BROWSER_REQUIRED("登录页需要浏览器渲染", false);

    private final String defaultMessage;
    private final boolean retryable;

    MucpErrorCode(String defaultMessage, boolean retryable) {
        this.defaultMessage = defaultMessage;
        this.retryable = retryable;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
