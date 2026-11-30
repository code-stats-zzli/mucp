package com.omni.framework.mucp;

import com.omni.framework.mucp.auth.AuthBroker;
import com.omni.framework.mucp.auth.ConfigCredentialVault;
import com.omni.framework.mucp.auth.DefaultAuthBroker;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.handoff.DefaultHandoffBridge;
import com.omni.framework.mucp.handoff.HandoffBridge;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.CapabilityHandoff;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.probe.FingerprintTable;
import com.omni.framework.mucp.message.ConnectRequest;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.probe.DefaultProbeEngine;
import com.omni.framework.mucp.probe.ProbeEngine;
import com.omni.framework.mucp.resolver.ConnectorDownloader;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.ConnectorResolver;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;
import com.omni.framework.mucp.session.DefaultSessionManager;
import com.omni.framework.mucp.session.SessionManager;
import com.omni.framework.mucp.util.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 默认编排实现：控制器不写业务，业务在 Runtime 层按协议阶段串联六个组件。 */
public class DefaultMucpRuntime implements MucpRuntime {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultMucpRuntime.class);

    private final RuntimeConfig config;
    private final ConnectorRegistry registry;
    private final DriverRegistry driverRegistry;
    private final DefaultAuthStrategyRegistry authStrategyRegistry;
    private final ProbeEngine probeEngine;
    private final ConnectorResolver connectorResolver;
    private final AuthBroker authBroker;
    private final SessionManager sessionManager;
    private final HandoffBridge handoffBridge;
    private final Map<String, Connection> connections = new ConcurrentHashMap<String, Connection>();

    /** 默认构造：自行创建驱动注册表与策略注册表，供纯 Java SE 使用。 */
    public DefaultMucpRuntime(RuntimeConfig config) {
        this(config, new DefaultDriverRegistry(config, new ServiceLoaderConnectorRegistry()), null);
    }

    /**
     * 可注入构造：供 Spring Boot 等容器把注册表作为 Bean 管理并扩展。
     *
     * @param driverRegistry 驱动注册表（可为外部注册好的实例）
     * @param authStrategyRegistry 授权策略注册表；null 时按配置创建默认实现
     */
    public DefaultMucpRuntime(RuntimeConfig config, DriverRegistry driverRegistry,
                              DefaultAuthStrategyRegistry authStrategyRegistry) {
        this.config = config;
        this.driverRegistry = driverRegistry == null
                ? new DefaultDriverRegistry(config, new ServiceLoaderConnectorRegistry()) : driverRegistry;
        this.registry = this.driverRegistry;
        ConnectorDownloader downloader = new ConnectorDownloader(registry);
        FingerprintTable fingerprintTable = FingerprintTable.defaults();
        fingerprintTable.addAll(config.getFingerprints());
        this.probeEngine = new DefaultProbeEngine(registry, fingerprintTable);
        this.connectorResolver = new ConnectorResolver(registry, downloader);
        this.authStrategyRegistry = authStrategyRegistry == null
                ? new DefaultAuthStrategyRegistry(config) : authStrategyRegistry;
        this.authBroker = new DefaultAuthBroker(new ConfigCredentialVault(config));
        this.sessionManager = new DefaultSessionManager(config);
        this.handoffBridge = new DefaultHandoffBridge(config);
    }

    public static MucpRuntime create(RuntimeConfig config) {
        return new DefaultMucpRuntime(config);
    }

    @Override
    public MucpResult connect(ConnectRequest request) throws MucpException {
        long started = System.currentTimeMillis();
        request.validate();

        MucpResult result = new MucpResult();
        result.setRequestId(request.getRequestId());
        result.getTrace().add(request.toJson());

        Endpoint endpoint = Endpoint.of(request.getEndpoint(), request.getPort());
        ConnectorConfig connectorConfig = buildConnectorConfig(endpoint);

        // PROBE：系统信息交流与协议识别
        SystemDescriptor descriptor = probeEngine.probe(endpoint, request.getPreferredConnector(), connectorConfig);
        result.setDescriptor(descriptor);
        result.getTrace().add(descriptor.toJson());
        if ("unknown".equalsIgnoreCase(descriptor.getSystemType())) {
            throw MucpException.of(MucpErrorCode.MUCP_PROTOCOL_UNKNOWN,
                    "无法识别端点协议，请指定 preferredConnector", request.getRequestId());
        }

        // RESOLVE + DOWNLOAD：连接器清单解析
        ConnectorManifest manifest = connectorResolver.resolve(descriptor);
        result.setManifest(manifest);
        result.getTrace().add(JsonUtil.write(resolveMessage(request, manifest)));

        // VERIFY：哈希与签名校验，失败即拒绝加载
        IntegrityVerifier.verify(manifest, config.getSigningSecret());

        MucpConnector connector = registry.get(manifest.getId());
        if (connector == null) {
            throw MucpException.of(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接器未加载: " + manifest.getId(), request.getRequestId());
        }

        // CONNECT + AUTH + CAPABILITIES
        Connection connection = connector.connect(endpoint, connectorConfig);
        AuthResult authResult = authBroker.authenticate(connector, connection,
                request.getCredentialRef(), connectorConfig);
        result.setAuthResult(authResult);

        CapabilityHint hint = connector.describeCapabilities(connection);
        result.setCapabilityHint(hint);

        // SESSION：托管会话
        MucpSession session = sessionManager.create(descriptor, authResult, endpoint,
                request.getCredentialRef(), connection.id());
        result.setSession(session);
        connections.put(session.getSessionId(), connection);
        result.getTrace().add(JsonUtil.write(sessionMessage(session)));

        // HANDOFF：移交能力入口给 MCP
        CapabilityHandoff handoff = handoffBridge.handoff(session, hint);
        result.setHandoff(handoff);
        result.getTrace().add(handoff.toJson());

        result.setElapsedMs(System.currentTimeMillis() - started);
        LOG.info("mucp connect done requestId={} sessionId={} connector={} elapsedMs={}",
                request.getRequestId(), session.getSessionId(), manifest.getId(), result.getElapsedMs());
        return result;
    }

    @Override
    public MucpSession getSession(String sessionId) throws MucpException {
        return sessionManager.get(sessionId);
    }

    @Override
    public CapabilityInvocation invoke(String sessionId, String capability,
                                       Map<String, String> params) throws MucpException {
        // 先校验会话有效性：过期或已关闭的会话不能执行任何能力
        sessionManager.get(sessionId);
        Connection connection = connections.get(sessionId);
        if (connection == null || !connection.isOpen()) {
            throw MucpException.of(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "会话对应的连接不存在或已关闭: " + sessionId, sessionId);
        }
        MucpConnector connector = registry.get(connection.connectorId());
        if (connector == null) {
            throw MucpException.of(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接器未加载: " + connection.connectorId(), sessionId);
        }
        long started = System.currentTimeMillis();
        CapabilityInvocation invocation = connector.invoke(connection, capability,
                params == null ? Collections.<String, String>emptyMap() : params,
                buildConnectorConfig(connection.endpoint()));
        invocation.setSessionId(sessionId);
        invocation.setConnectorId(connector.id());
        invocation.setElapsedMs(System.currentTimeMillis() - started);
        LOG.info("capability invoked sessionId={} connector={} capability={} success={} elapsedMs={}",
                sessionId, connector.id(), capability, invocation.isSuccess(), invocation.getElapsedMs());
        return invocation;
    }

    @Override
    public void close(String sessionId) {
        // 关闭必须幂等：会话可能已过期/已回收，不能因此中断批量清理
        Connection connection = connections.remove(sessionId);
        if (connection != null) {
            MucpConnector connector = registry.get(connection.connectorId());
            if (connector != null) {
                connector.close(connection);
            }
        }
        sessionManager.close(sessionId);
    }

    @Override
    public void closeAll() {
        for (String sessionId : connections.keySet()) {
            close(sessionId);
        }
        if (driverRegistry instanceof DefaultDriverRegistry) {
            ((DefaultDriverRegistry) driverRegistry).close();
        }
    }

    private ConnectorConfig buildConnectorConfig(Endpoint endpoint) {
        Map<String, String> options = new LinkedHashMap<String, String>();
        for (RuntimeConfig.EndpointConfig ec : config.getEndpoints().values()) {
            if (ec.getEndpoint() != null && ec.getEndpoint().equalsIgnoreCase(endpoint.getHost())
                    && ec.getPort() != null && ec.getPort() == endpoint.getPort()) {
                options.put("homeUrl", ec.getHomeUrl() == null ? "" : ec.getHomeUrl());
                options.put("systemType", ec.getSystemType() == null ? "" : ec.getSystemType());
                break;
            }
        }
        ConnectorConfig connectorConfig = new ConnectorConfig(config.isMock(), config.getRequestTimeoutMs(), options);
        // 驱动描述若声明了 authStrategy，则注入可插拔授权策略；否则走驱动原生认证。
        String connectorId = null;
        for (RuntimeConfig.EndpointConfig ec : config.getEndpoints().values()) {
            if (ec.getEndpoint() != null && ec.getEndpoint().equalsIgnoreCase(endpoint.getHost())
                    && ec.getPort() != null && ec.getPort() == endpoint.getPort()) {
                connectorId = ec.getConnector();
            }
        }
        String strategyId = driverRegistry.authStrategyFor(connectorId);
        if (strategyId != null) {
            AuthStrategy strategy = authStrategyRegistry.get(strategyId);
            connectorConfig.setAuthStrategy(strategy);
            LOG.info("auth strategy bound connector={} strategy={}", connectorId, strategy.id());
        }
        return connectorConfig;
    }

    private static Map<String, Object> resolveMessage(ConnectRequest request, ConnectorManifest manifest) {
        Map<String, Object> message = new LinkedHashMap<String, Object>();
        message.put("type", "mucp.connector.resolve");
        message.put("requestId", request.getRequestId());
        message.put("timestamp", com.omni.framework.mucp.util.Ids.nowIso());
        message.put("connector", manifest.getId());
        message.put("version", manifest.getVersion());
        message.put("downloadUrl", manifest.getDownloadUrl());
        message.put("sha256", manifest.getSha256());
        message.put("signature", manifest.getSignature());
        return message;
    }

    private static Map<String, Object> sessionMessage(MucpSession session) {
        Map<String, Object> message = new LinkedHashMap<String, Object>();
        message.put("type", "mucp.session.created");
        message.put("requestId", com.omni.framework.mucp.util.Ids.requestId());
        message.put("timestamp", com.omni.framework.mucp.util.Ids.nowIso());
        message.put("sessionId", session.getSessionId());
        message.put("systemType", session.getSystemType());
        message.put("capabilitiesEndpoint", session.getCapabilitiesEndpoint());
        return message;
    }
}
