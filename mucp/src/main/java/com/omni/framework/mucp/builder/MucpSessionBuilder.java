package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
import com.omni.framework.mucp.session.DefaultMucpSessionManager;
import com.omni.framework.mucp.session.MucpSessionManager;

import java.util.Properties;

/**
 * MUCP 最上层入口：会话构建器。
 *
 * <p>职责链（一条线，自上而下）：
 * <pre>
 *   MucpSessionBuilder
 *     → MucpConnectorBuilder            六步模板建连（PARSE/RESOLVE/PROBE/VERIFY/LOAD/CONNECT）
 *       → MucpDriverManager.getConnection(url, credential)   静态表取驱动，一步建连
 *         → MucpDriver.getConnection(url, credential)   建连（认证）后返回完整活连接
 *     → MucpSessionManager.open(connection)             会话是本层的事
 * </pre>
 *
 * <p>URL 支持两种形态：{@code host:port} 裸端点，或
 * {@code mucp:mysql://host:3306/db?useSSL=false}；props 可为空，缺的信息由探测 + 目录推断。</p>
 */
public class MucpSessionBuilder {

    private final MucpConnectorBuilder connectorBuilder;
    private final MucpSessionManager sessionManager;

    public MucpSessionBuilder(MucpConfig config) {
        this(new MucpConnectorBuilder(config), new DefaultMucpSessionManager(config));
    }

    public MucpSessionBuilder(MucpConnectorBuilder connectorBuilder, MucpSessionManager sessionManager) {
        this.connectorBuilder = connectorBuilder;
        this.sessionManager = sessionManager;
    }

    /** 构建会话：URL + props → 完整活连接 → 交给会话管理器托管。 */
    public MucpSession build(String url, Properties props) throws MucpException {
        return sessionManager.open(connect(url, props));
    }

    public MucpSession build(String url) throws MucpException {
        return build(url, new Properties());
    }

    /**
     * 从已解析端点构建会话：上层不必再把 {@code ResolvedEndpoint} 拆成 URL + props，
     * 只走 {@link ResolvedEndpoint#toUrl()} 一个转换。
     */
    public MucpSession build(ResolvedEndpoint resolved) throws MucpException {
        return sessionManager.open(connect(resolved));
    }

    /** 只建连、不创建会话：拿到的是已授权的活连接，脱离会话独立使用。 */
    public MucpConnector connect(String url, Properties props) throws MucpException {
        return connectorBuilder.build(url, props);
    }

    public MucpConnector connect(String url) throws MucpException {
        return connect(url, new Properties());
    }

    public MucpConnector connect(ResolvedEndpoint resolved) throws MucpException {
        return connectorBuilder.build(resolved);
    }

    /** 会话管理器：统一托管全部会话与活连接。 */
    public MucpSessionManager sessionManager() {
        return sessionManager;
    }
}
