package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.McpConfig;
import com.omni.framework.mucp.connection.MucpConnection;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.session.MucpSessionManager;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP 会话构造器：JDBC DriverManager 式的顶层入口。
 *
 * <p>调用方只需要一行：
 * <pre>{@code
 *   MucpConnection conn = new McpSessionBuilder(mcpConfig)
 *           .build("mucp:mysql://10.0.0.5:3306/demo?useSSL=false", props);
 *   conn.invoke("query", params);
 * }</pre>
 *
 * <p>URL 可以是 {@code host:port} 裸端点，也可以是 {@code mucp:协议//host:port/db?参数}；
 * props 可为空，缺的信息由底层探测 + 目录推断。六步骤由内部 ConnectorBuilder 执行，
 * build 产出的活连接已注册进 SessionManager；HANDOFF 由上层应用自行处理。</p>
 */
public class McpSessionBuilder {

    private final McpConfig mcp;
    private final MucpConnectorBuilder connectorBuilder;

    public McpSessionBuilder(McpConfig mcp) {
        this(mcp, new MucpConnectorBuilder(mcp));
    }

    public McpSessionBuilder(McpConfig mcp, MucpConnectorBuilder connectorBuilder) {
        this.mcp = mcp;
        this.connectorBuilder = connectorBuilder;
    }

    /** 一行建连：URL + props → 活连接（内部已注册会话）。 */
    public MucpConnection build(String url, Map<String, String> props) throws MucpException {
        MucpUrl parsed = MucpUrl.parse(url);
        return connectorBuilder.build(parsed, props == null ? Collections.<String, String>emptyMap() : props);
    }

    /** 最简入口：无 props。 */
    public MucpConnection build(String url) throws MucpException {
        return build(url, Collections.<String, String>emptyMap());
    }

    /** 按 URL 解析 + 六步，显式传凭证引用（等价于 props 里放 credential）。 */
    public MucpConnection build(String url, String credentialRef) throws MucpException {
        Map<String, String> props = new LinkedHashMap<String, String>();
        if (credentialRef != null && !credentialRef.trim().isEmpty()) {
            props.put("credential", credentialRef);
        }
        return build(url, props);
    }

    /** 从 URL 解析出会话（不建连时的轻量探测入口）。 */
    public MucpUrl parse(String url) {
        return MucpUrl.parse(url);
    }

    /** 顶层持有的会话管理器：上层从这里取 session、拿连接对象执行能力。 */
    public MucpSessionManager sessionManager() {
        return connectorBuilder.sessionManager();
    }

    /** 便捷：按 sessionId 取会话。 */
    public MucpSession session(String sessionId) throws MucpException {
        return sessionManager().get(sessionId);
    }

    public McpConfig config() {
        return mcp;
    }
}
