package com.omni.framework.mucp;

import com.omni.framework.mucp.auth.AuthBroker;
import com.omni.framework.mucp.auth.ConfigCredentialVault;
import com.omni.framework.mucp.auth.DefaultAuthBroker;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.handoff.DefaultHandoffBridge;
import com.omni.framework.mucp.handoff.HandoffBridge;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.CapabilityHandoff;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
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
import com.omni.framework.mucp.resolver.EndpointResolver;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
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

/**
 * 默认编排：端点解析结果 → 该连接器的驱动 → 连接 → 授权 → 会话 → 能力移交。
 *
 * <p>连接器负责探测与能力，驱动负责类加载/取连接/授权；两者通过端点解析结果里的
 * connector 与 mucpDriver 绑定，运行期不再做任何"按类型选举"。</p>
 */
public class DefaultMucpRuntime implements MucpRuntime {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultMucpRuntime.class);

    private final RuntimeConfig config;
    private final ConnectorRegistry connectorRegistry;
    private final DriverRegistry driverRegistry;
    private final DefaultAuthStrategyRegistry authStrategyRegistry;
    private final ProbeEngine probeEngine;
    private final ConnectorResolver connectorResolver;
    private final AuthBroker authBroker;
    private final SessionManager sessionManager;
    private final HandoffBridge handoffBridge;
    private final Map<String, Connection> connections = new ConcurrentHashMap<String, Connection>();
    private final Map<String, String> driverBySession = new ConcurrentHashMap<String, String>();

    /** 默认构造：自行创建两张注册表，供纯 Java SE 使用。 */
    public DefaultMucpRuntime(RuntimeConfig config) {
        this(config, new ServiceLoaderConnectorRegistry(),
                new DefaultDriverRegistry(config), null);
    }

    /** 可注入构造：供 Spring Boot 把两张注册表作为独立 Bean 管理。 */
    public DefaultMucpRuntime(RuntimeConfig config, ConnectorRegistry connectorRegistry,
                              DriverRegistry driverRegistry,
                              DefaultAuthStrategyRegistry authStrategyRegistry) {
        this.config = config;
        this.connectorRegistry = connectorRegistry == null
                ? new ServiceLoaderConnectorRegistry() : connectorRegistry;
        this.driverRegistry = driverRegistry == null
                ? new DefaultDriverRegistry(config) : driverRegistry;
        ConnectorDownloader downloader = new ConnectorDownloader(this.connectorRegistry);
        this.probeEngine = new DefaultProbeEngine(this.connectorRegistry);
        this.connectorResolver = new ConnectorResolver(this.connectorRegistry, downloader);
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

        ResolvedEndpoint resolved = resolveTarget(request);
        Endpoint endpoint = Endpoint.of(resolved.getHost(), resolved.getPort());

        // 1) 驱动：解析阶段已确认属于该连接器，这里只按 id 取实例
        DriverDescriptor driverDescriptor = driverRegistry.descriptor(resolved.getMucpDriverId());
        if (driverDescriptor == null || driverDescriptor.getDriver() == null) {
            throw MucpException.of(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动未注册: " + resolved.getMucpDriverId(), request.getRequestId());
        }
        MucpDriver driver = driverDescriptor.getDriver();
        String connectorType = resolved.getConnectorId();

        MucpConnector connector = connectorRegistry.get(connectorType);
        if (connector == null) {
            throw MucpException.of(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接器未加载: " + connectorType, request.getRequestId());
        }

        ConnectorConfig connectorConfig = buildConnectorConfig(resolved);
        result.getTrace().add(JsonUtil.write(resolved.toMap()));

        // 2) PROBE：连上去确认协议；探测不出时回落到解析结果
        SystemDescriptor descriptor = probeEngine.probe(endpoint, connectorType, connectorConfig);
        if ("unknown".equalsIgnoreCase(descriptor.getSystemType())) {
            descriptor = new SystemDescriptor(resolved.getSystemKey(), resolved.getProtocol(),
                    resolved.getVersion(), 100);
            descriptor.setConnector(connectorType);
            descriptor.setConnectorVersion(connector.manifest().getVersion());
        }
        result.setDescriptor(descriptor);
        result.getTrace().add(descriptor.toJson());

        // 3) RESOLVE：连接器能力清单
        ConnectorManifest manifest = connectorResolver.resolve(descriptor);
        result.setManifest(manifest);
        result.getTrace().add(JsonUtil.write(resolveMessage(request, manifest)));
        IntegrityVerifier.validate(manifest);
        IntegrityVerifier.verify(driverDescriptor, config.getSigningSecret());

        // 4) CONNECT + AUTH
        Connection connection = driver.getConnection(endpoint, connectorConfig);
        if (connection instanceof ManagedConnection) {
            ((ManagedConnection) connection).setDriverKey(driverDescriptor.getId());
        }
        AuthResult authResult = authBroker.authenticate(driver, connection,
                resolved.getCredentialRef(), connectorConfig);
        result.setAuthResult(authResult);

        // 5) 能力与会话
        CapabilityHint hint = connector.describeCapabilities(connection);
        result.setCapabilityHint(hint);

        MucpSession session = sessionManager.create(descriptor, authResult, endpoint,
                resolved.getCredentialRef(), connection.id());
        session.setConnector(connectorType);
        result.setSession(session);
        connections.put(session.getSessionId(), connection);
        driverBySession.put(session.getSessionId(), driverDescriptor.getId());
        result.getTrace().add(JsonUtil.write(sessionMessage(session)));

        CapabilityHandoff handoff = handoffBridge.handoff(session, hint);
        result.setHandoff(handoff);
        result.getTrace().add(handoff.toJson());

        result.setElapsedMs(System.currentTimeMillis() - started);
        LOG.info("mucp connect done requestId={} sessionId={} connector={} driver={} system={} elapsedMs={}",
                request.getRequestId(), session.getSessionId(), connectorType,
                driverDescriptor.getId(), resolved.getSystemKey(), result.getElapsedMs());
        return result;
    }

    /** 有 key 用解析结果；没有 key 就地把请求当临时端点解析一遍。 */
    private ResolvedEndpoint resolveTarget(ConnectRequest request) {
        String key = request.getEndpointKey();
        if (key != null && !key.trim().isEmpty()) {
            ResolvedEndpoint resolved = config.resolved(key);
            if (resolved == null) {
                throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                        "未配置的端点: " + key);
            }
            return resolved;
        }
        RuntimeConfig.EndpointConfig adhoc = new RuntimeConfig.EndpointConfig();
        adhoc.setEndpoint(request.getEndpoint());
        adhoc.setPort(request.getPort());
        adhoc.setCredentialRef(request.getCredentialRef());
        String preferred = request.getPreferredConnector();
        if (preferred != null && !preferred.trim().isEmpty()) {
            if (config.getCatalog().driver(preferred) != null) {
                adhoc.setMucpDriver(preferred);
            } else {
                adhoc.setConnector(preferred);
            }
        }
        return EndpointResolver.resolve("adhoc", adhoc, config.getCatalog());
    }

    private ConnectorConfig buildConnectorConfig(ResolvedEndpoint resolved) {
        Map<String, String> options = new LinkedHashMap<String, String>();
        put(options, "systemType", resolved.getSystemKey());
        put(options, "protocol", resolved.getProtocol());
        put(options, "homeUrl", resolved.getHomeUrl());
        put(options, "subsystem", resolved.getSubsystem());
        put(options, "driverClass", resolved.getDriverClassName());
        if ("database-connector".equals(resolved.getConnectorId())) {
            put(options, "databaseType", resolved.getSystemKey());
        }
        if (resolved.getSendHost() != null) {
            put(options, "send.host", resolved.getSendHost());
            put(options, "send.protocol", resolved.getSendProtocol());
            if (resolved.getSendPort() != null) {
                put(options, "send.port", String.valueOf(resolved.getSendPort()));
            }
        }
        ConnectorConfig connectorConfig =
                new ConnectorConfig(config.isMock(), config.getRequestTimeoutMs(), options);
        String strategyId = resolved.getAuth();
        if (strategyId != null) {
            AuthStrategy strategy = authStrategyRegistry.get(strategyId);
            if (strategy == null) {
                throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED,
                        "授权策略未注册: " + strategyId);
            }
            connectorConfig.setAuthStrategy(strategy);
            LOG.info("auth strategy bound driver={} strategy={}",
                    resolved.getMucpDriverId(), strategy.id());
        }
        return connectorConfig;
    }

    private static void put(Map<String, String> options, String key, String value) {
        if (value != null && !value.trim().isEmpty()) {
            options.put(key, value);
        }
    }

    @Override
    public MucpSession getSession(String sessionId) throws MucpException {
        return sessionManager.get(sessionId);
    }

    @Override
    public CapabilityInvocation invoke(String sessionId, String capability,
                                       Map<String, String> params) throws MucpException {
        sessionManager.get(sessionId);
        Connection connection = connections.get(sessionId);
        if (connection == null || !connection.isOpen()) {
            throw MucpException.of(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "会话对应的连接不存在或已关闭: " + sessionId, sessionId);
        }
        String connectorType = connection.connectorType();
        MucpConnector connector = connectorRegistry.get(connectorType);
        if (connector == null) {
            throw MucpException.of(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接器未加载: " + connectorType, sessionId);
        }
        long started = System.currentTimeMillis();
        CapabilityInvocation invocation = connector.invoke(connection, capability,
                params == null ? Collections.<String, String>emptyMap() : params,
                buildInvokeConfig(connection));
        invocation.setSessionId(sessionId);
        invocation.setConnectorId(connector.id());
        invocation.setElapsedMs(System.currentTimeMillis() - started);
        LOG.info("capability invoked sessionId={} connector={} capability={} success={} elapsedMs={}",
                sessionId, connector.id(), capability, invocation.isSuccess(), invocation.getElapsedMs());
        return invocation;
    }

    private ConnectorConfig buildInvokeConfig(Connection connection) {
        Map<String, String> options = new LinkedHashMap<String, String>();
        options.put("driverKey", connection.driverKey() == null ? "" : connection.driverKey());
        return new ConnectorConfig(config.isMock(), config.getRequestTimeoutMs(), options);
    }

    @Override
    public void close(String sessionId) {
        Connection connection = connections.remove(sessionId);
        String driverId = driverBySession.remove(sessionId);
        if (connection != null && driverId != null) {
            MucpDriver driver = driverRegistry.driver(driverId);
            if (driver != null) {
                driver.close(connection);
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

    /** 供诊断接口暴露两张注册表。 */
    public ConnectorRegistry connectorRegistry() {
        return connectorRegistry;
    }

    public DriverRegistry driverRegistry() {
        return driverRegistry;
    }

    private static Map<String, Object> resolveMessage(ConnectRequest request, ConnectorManifest manifest) {
        Map<String, Object> message = new LinkedHashMap<String, Object>();
        message.put("type", "mucp.connector.resolve");
        message.put("requestId", request.getRequestId());
        message.put("timestamp", com.omni.framework.mucp.util.Ids.nowIso());
        message.put("connector", manifest.getId());
        message.put("version", manifest.getVersion());
        message.put("protocols", manifest.getProtocols());
        message.put("systemTypes", manifest.getSystemTypes());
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
