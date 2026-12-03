package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.session.MucpSessionManager;

import java.util.Properties;

/**
 * MUCP 最上层入口：会话构建器。
 *
 * <p>职责链（一条线，自上而下）：
 * <pre>
 *   MucpSessionBuilder
 *     → MucpConnectorBuilder            六步模板
 *       → MucpDriverManager.getConnection(url, props)
 *         → MucpDriver                 真实驱动建连 + 授权
 * </pre>
 *
 * <p>URL 支持两种形态：{@code host:port} 裸端点，或
 * {@code mucp:mysql://host:3306/db?useSSL=false}；props 可为空，缺的信息由探测 + 目录推断。</p>
 */
public class MucpSessionBuilder {

    private final MucpConnectorBuilder connectorBuilder;

    public MucpSessionBuilder(MucpConfig config) {
        this(new MucpConnectorBuilder(config));
    }

    public MucpSessionBuilder(MucpConnectorBuilder connectorBuilder) {
        this.connectorBuilder = connectorBuilder;
    }

    /** 构建会话：URL + props → 已托管会话（会话挂着已授权的活连接）。 */
    public MucpSession build(String url, Properties props) throws MucpException {
        return connect(url, props).session();
    }

    public MucpSession build(String url) throws MucpException {
        return build(url, new Properties());
    }

    /** 直接拿活连接，等价于 {@code build(url, props).getConnection()}。 */
    public MucpConnector connect(String url, Properties props) throws MucpException {
        return connectorBuilder.build(url, props);
    }

    public MucpConnector connect(String url) throws MucpException {
        return connect(url, new Properties());
    }

    /** 会话管理器：统一托管全部会话与活连接。 */
    public MucpSessionManager sessionManager() {
        return connectorBuilder.sessionManager();
    }
}
