package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.session.MucpSessionManager;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MUCP 最上层入口：会话构建器。
 *
 * <p>职责链（一条线，自上而下）：
 * <pre>
 *   MucpSessionBuilder
 *     → MucpConnectorBuilder            六步模板编排
 *       → MucpDriverManager.getConnection
 *         → MucpDriver.getConnection    真实驱动建连
 * </pre>
 *
 * <p>URL 支持两种形态：{@code host:port} 裸端点，或
 * {@code mucp:mysql://host:3306/db?useSSL=false}；props 可为空，缺的信息由底层探测 + 配置推断。</p>
 *
 * <p>构建完成后的会话已注册进 {@link MucpSessionManager}，会话与活连接 1:1 绑定。</p>
 */
public class MucpSessionBuilder {

    private final MucpConfig config;
    private final MucpConnectorBuilder connectorBuilder;

    public MucpSessionBuilder(MucpConfig config) {
        this.config = config;
        this.connectorBuilder = new MucpConnectorBuilder(config);
    }

    public MucpSessionBuilder(MucpConfig config, MucpConnectorBuilder connectorBuilder) {
        this.config = config;
        this.connectorBuilder = connectorBuilder;
    }

    /** 构建会话：URL + props → 已注册的会话（会话上挂着活连接）。 */
    public MucpSession build(String url, Map<String, String> props) throws MucpException {
        return connectorBuilder.build(MucpUrl.parse(url), safe(props)).session();
    }

    public MucpSession build(String url) throws MucpException {
        return build(url, Collections.<String, String>emptyMap());
    }

    /** 构建会话：URL + 单个凭证引用。 */
    public MucpSession build(String url, String credentialRef) throws MucpException {
        Map<String, String> props = new LinkedHashMap<String, String>();
        if (credentialRef != null && !credentialRef.trim().isEmpty()) {
            props.put("credential", credentialRef);
        }
        return build(url, props);
    }

    /** 便捷入口：直接拿活连接（等价于 build(...).getConnection()）。 */
    public MucpConnector connect(String url, Map<String, String> props) throws MucpException {
        return connectorBuilder.build(MucpUrl.parse(url), safe(props));
    }

    public MucpConnector connect(String url) throws MucpException {
        return connect(url, Collections.<String, String>emptyMap());
    }

    public MucpConnector connect(String url, String credentialRef) throws MucpException {
        Map<String, String> props = new LinkedHashMap<String, String>();
        if (credentialRef != null && !credentialRef.trim().isEmpty()) {
            props.put("credential", credentialRef);
        }
        return connect(url, props);
    }

    /** 会话管理器：统一托管全部会话。 */
    public MucpSessionManager sessionManager() {
        return connectorBuilder.sessionManager();
    }

    public MucpConfig config() {
        return config;
    }

    private static Map<String, String> safe(Map<String, String> props) {
        return props == null ? Collections.<String, String>emptyMap() : props;
    }
}
