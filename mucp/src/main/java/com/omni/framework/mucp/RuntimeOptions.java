package com.omni.framework.mucp;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

/**
 * 运行时选项：进程级开关与阈值，跟"连哪个目标"无关。
 *
 * <p>它<b>不</b>进 {@link com.omni.framework.mucp.url.MucpUrl}：URL 只描述目标
 * （host / port / 库名 / 端点参数），mock、超时、会话 TTL、签名密钥是部署期决定，
 * 混进 URL 会让同一个目标在 mock 与 live 下变成两个不同的传输格式，也会把
 * "运行时状态"泄漏给驱动与连接器。</p>
 *
 * <p>注入方式：驱动在装配时通过 {@code bind} 拿到，连接器通过 {@code configure} 拿到，
 * 探测器通过 {@link com.omni.framework.mucp.probe.ProbeRequest} 拿到。
 * 三者看到的是同一份实例，改开关立即生效。</p>
 */
public final class RuntimeOptions {

    /** 默认 LIVE：静默返回假数据不该是安全敏感系统的默认行为；demo 配置显式开启 mock。 */
    private boolean mock = false;
    private int requestTimeoutMs = 5000;
    private int sessionTtlMinutes = 30;
    private String mcpServer = "mcp://mucp/local";
    private String signingSecret = "mucp-dev-signing-secret-change-me";

    /** 启动校验：只校验运行时参数本身，目录校验留在 MucpConfig。 */
    public void validate() {
        if (requestTimeoutMs <= 0) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "runtime.requestTimeoutMs 必须大于 0");
        }
        if (sessionTtlMinutes <= 0) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "runtime.sessionTtlMinutes 必须大于 0");
        }
        if (signingSecret == null || signingSecret.length() < 8) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "registry.signingSecret 长度必须至少 8 位");
        }
        if (mcpServer == null || !mcpServer.startsWith("mcp://")) {
            throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_HANDOFF_FAILED,
                    "runtime.mcpServer 必须是 mcp:// 开头的 URI");
        }
    }

    /** 全流程模拟：不联网、凭证可占位。 */
    public boolean isMock() { return mock; }

    public void setMock(boolean mock) { this.mock = mock; }

    public int getRequestTimeoutMs() { return requestTimeoutMs; }

    public void setRequestTimeoutMs(int requestTimeoutMs) { this.requestTimeoutMs = requestTimeoutMs; }

    public int getSessionTtlMinutes() { return sessionTtlMinutes; }

    public void setSessionTtlMinutes(int sessionTtlMinutes) { this.sessionTtlMinutes = sessionTtlMinutes; }

    public String getMcpServer() { return mcpServer; }

    public void setMcpServer(String mcpServer) { this.mcpServer = mcpServer; }

    public String getSigningSecret() { return signingSecret; }

    public void setSigningSecret(String signingSecret) { this.signingSecret = signingSecret; }
}
