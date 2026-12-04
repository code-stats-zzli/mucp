package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.session.DefaultMucpSessionManager;
import com.omni.framework.mucp.session.MucpSessionManager;
import com.omni.framework.mucp.spec.EndpointSpec;

import java.util.Properties;

/**
 * MUCP 最上层入口：会话构建器。
 *
 * <p>职责链（一条线，自上而下）：
 * <pre>
 *   MucpSessionBuilder
 *     → MucpConnectorBuilder          PARSE → RESOLVE → PROBE → VERIFY → LOAD → CONNECT
 *       → MucpDriverManager.getConnection(url, credential)   静态表取驱动，一步建连
 *         → MucpDriver.getConnection(url, credential)        建连（认证）后返回完整活连接
 *     → MucpSessionManager.open(connection)                  会话是本层的事
 * </pre>
 *
 * <p>入参三种写法，全部归一为 {@link EndpointSpec}：URL 字符串、Spec（已写完字段）、
 * 已解析的 {@link EndpointFacts}（配置端点走这条，跳过 PARSE/RESOLVE）。</p>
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

    /** 意图 → 会话：字段已在 Spec 里写完，不再拼 URL 与 props。 */
    public MucpSession build(EndpointSpec spec) throws MucpException {
        return sessionManager.open(connect(spec));
    }

    /** 已解析端点 → 会话：配置端点走这条，跳过 PARSE/RESOLVE。 */
    public MucpSession build(EndpointFacts facts) throws MucpException {
        return sessionManager.open(connect(facts));
    }

    /** 只建连、不创建会话：拿到的是已授权的活连接，脱离会话独立使用。 */
    public MucpConnector connect(String url, Properties props) throws MucpException {
        return connectorBuilder.build(url, props);
    }

    public MucpConnector connect(String url) throws MucpException {
        return connect(url, new Properties());
    }

    public MucpConnector connect(EndpointSpec spec) throws MucpException {
        return connectorBuilder.build(spec);
    }

    public MucpConnector connect(EndpointFacts facts) throws MucpException {
        return connectorBuilder.build(facts);
    }

    /** 会话管理器：统一托管全部会话与活连接。 */
    public MucpSessionManager sessionManager() {
        return sessionManager;
    }
}
