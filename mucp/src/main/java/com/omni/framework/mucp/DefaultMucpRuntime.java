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
import com.omni.framework.mucp.probe.FingerprintTable;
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

/**
 * 默认编排：连接器（统一能力层）与驱动（类名+版本的连接/授权实现）两条独立注册表。
 *
 * <p>connect 链路：endpoint → 选择驱动 → 由驱动的 connectorType 找到连接器 →
 * PROBE → RESOLVE → VERIFY → DRIVER.connect + AUTH → SESSION → HANDOFF。
 * invoke 只走连接器；close 只走驱动。</p>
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
        FingerprintTable fingerprintTable = FingerprintTable.defaults();
        fingerprintTable.addAll(config.getFingerprints());
        this.probeEngine = new DefaultProbeEngine(this.connectorRegistry, fingerprintTable);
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

        Endpoint endpoint = Endpoint.of(request.getEndpoint(), request.getPort());
        RuntimeConfig.EndpointConfig endpointConfig = findEndpointConfig(endpoint, request);

        // 1) 选择驱动：端点显式指定优先；否则按系统类型/连接器类型选举最优
        String driverRef = resolveDriverRef(request, endpointConfig);
        DriverDescriptor driverDescriptor = selectDriver(driverRef, endpointConfig, request);
        if (driverDescriptor == null || driverDescriptor.getDriver() == null) {
            throw MucpException.of(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "无法选择驱动: " + driverRef, request.getRequestId());
        }
        MucpDriver driver = driverDescriptor.getDriver();
        String connectorType = driverDescriptor.getConnectorType();

        ConnectorConfig connectorConfig = buildConnectorConfig(endpoint, driverDescriptor, endpointConfig);

        // 2) PROBE：系统信息交流与协议识别（走统一连接器）
        SystemDescriptor descriptor = probeEngine.probe(endpoint, connectorType, connectorConfig);
        result.setDescriptor(descriptor);
        result.getTrace().add(descriptor.toJson());
        if ("unknown".equalsIgnoreCase(descriptor.getSystemType())) {
            // 驱动已显式选中时允许继续，避免指纹表未覆盖的新类型被卡死
            if (driverRef == null) {
                throw MucpException.of(MucpErrorCode.MUCP_PROTOCOL_UNKNOWN,
                        "无法识别端点协议，请指定驱动", request.getRequestId());
            }
            descriptor.setSystemType(driverDescriptor.getSystemTypes().isEmpty()
                    ? "unknown" : driverDescriptor.getSystemTypes().get(0));
        }

        // 3) RESOLVE：连接器能力清单解析（纯能力描述，无驱动分发信息）
        ConnectorManifest manifest = connectorResolver.resolve(descriptor);
        result.setManifest(manifest);
        result.getTrace().add(JsonUtil.write(resolveMessage(request, manifest)));

        // 4) VERIFY：校验对象是驱动描述符（下载/签名信息归驱动配置），失败即拒绝加载
        IntegrityVerifier.validate(manifest);
        IntegrityVerifier.verify(driverDescriptor, config.getSigningSecret());

        MucpConnector connector = connectorRegistry.get(connectorType);
        if (connector == null) {
            throw MucpException.of(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接器未加载: " + connectorType, request.getRequestId());
        }

        // 5) CONNECT + AUTH：由驱动 load() → getConnection() → authenticate()
        Connection connection = driver.getConnection(endpoint, connectorConfig);
        if (connection instanceof ManagedConnection) {
            ((ManagedConnection) connection).setDriverKey(driverDescriptor.key());
        }
        AuthResult authResult = authBroker.authenticate(driver, connection,
                request.getCredentialRef(), connectorConfig);
        result.setAuthResult(authResult);

        // 6) CAPABILITIES：由统一连接器描述能力
        CapabilityHint hint = connector.describeCapabilities(connection);
        result.setCapabilityHint(hint);

        // 7) SESSION：托管会话，绑定连接器类型与驱动身份
        MucpSession session = sessionManager.create(descriptor, authResult, endpoint,
                request.getCredentialRef(), connection.id());
        session.setConnector(connectorType);
        result.setSession(session);
        connections.put(session.getSessionId(), connection);
        driverBySession.put(session.getSessionId(), driverDescriptor.key());
        result.getTrace().add(JsonUtil.write(sessionMessage(session)));

        // 8) HANDOFF：移交能力入口给 MCP
        CapabilityHandoff handoff = handoffBridge.handoff(session, hint);
        result.setHandoff(handoff);
        result.getTrace().add(handoff.toJson());

        result.setElapsedMs(System.currentTimeMillis() - started);
        LOG.info("mucp connect done requestId={} sessionId={} connector={} driver={} elapsedMs={}",
                request.getRequestId(), session.getSessionId(), connectorType,
                driverDescriptor.key(), result.getElapsedMs());
        return result;
    }

    private RuntimeConfig.EndpointConfig findEndpointConfig(Endpoint endpoint, ConnectRequest request) {
        for (RuntimeConfig.EndpointConfig ec : config.getEndpoints().values()) {
            if (ec.getEndpoint() != null && ec.getEndpoint().equalsIgnoreCase(endpoint.getHost())
                    && ec.getPort() != null && ec.getPort() == endpoint.getPort()) {
                return ec;
            }
        }
        return null;
    }

    /** 端点配置优先，其次请求里的 preferredConnector 字段（兼容旧语义）。 */
    private String resolveDriverRef(ConnectRequest request, RuntimeConfig.EndpointConfig endpointConfig) {
        if (endpointConfig != null && endpointConfig.driverRef() != null) {
            return endpointConfig.driverRef();
        }
        return request.getPreferredConnector();
    }

    /**
     * 驱动选择：显式引用 → 小类 systemType → 大类连接器默认驱动 → 指纹推断。
     *
     * <p>小类（github / mysql / 163 / linux）先按精确 systemType 命中；未命中时
     * 映射到大类连接器（web/database/ssh/mail-connector）取默认驱动，实现"配置小类
     * 自动关联大类驱动与连接"。四大类默认驱动由 ServiceLoader 发现的 builtin 提供。</p>
     */
    private DriverDescriptor selectDriver(String driverRef, RuntimeConfig.EndpointConfig endpointConfig,
                                          ConnectRequest request) throws MucpException {
        if (driverRef != null && !driverRef.trim().isEmpty()) {
            DriverDescriptor descriptor = driverRegistry.resolve(driverRef.trim());
            if (descriptor == null) {
                throw MucpException.of(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "指定的驱动不存在: " + driverRef, request.getRequestId());
            }
            return descriptor;
        }
        String systemType = endpointConfig == null ? null : endpointConfig.getSystemType();
        DriverDescriptor bySystem = selectBySystemType(systemType);
        if (bySystem != null) {
            return bySystem;
        }
        // 无端点配置时靠指纹表推断系统类型，再走同一套小类→大类关联
        return selectBySystemType(inferSystemType(request));
    }

    /** 小类 systemType → 精确驱动 → 大类连接器默认驱动。 */
    private DriverDescriptor selectBySystemType(String systemType) {
        if (systemType == null || systemType.trim().isEmpty()) {
            return null;
        }
        DriverDescriptor bySystem = driverRegistry.bestForSystemType(systemType);
        if (bySystem != null) {
            return bySystem;
        }
        String connectorType = com.omni.framework.mucp.probe.SystemTypeFamily.connectorTypeOf(systemType);
        if (connectorType == null) {
            return null;
        }
        return driverRegistry.bestForConnector(connectorType);
    }

    private String inferSystemType(ConnectRequest request) {
        FingerprintTable table = FingerprintTable.defaults();
        table.addAll(config.getFingerprints());
        return table.systemType(request.getPort());
    }

    private ConnectorConfig buildConnectorConfig(Endpoint endpoint, DriverDescriptor driver,
                                                 RuntimeConfig.EndpointConfig endpointConfig) {
        Map<String, String> options = new LinkedHashMap<String, String>();
        if (endpointConfig != null) {
            if (endpointConfig.getHomeUrl() != null) {
                options.put("homeUrl", endpointConfig.getHomeUrl());
            }
            if (endpointConfig.getSystemType() != null) {
                options.put("systemType", endpointConfig.getSystemType());
            }
        }
        // 驱动自身的选项（jdbcUrlTemplate / ssh.user 等），使同一连接器下多驱动差异配置
        options.putAll(driver.getOptions());
        if (driver.getDatabaseType() != null) {
            options.put("databaseType", driver.getDatabaseType());
        }
        if (driver.getDriverClass() != null) {
            options.put("driverClass", driver.getDriverClass());
        }
        // 大类驱动加载的是小类驱动类：按端点小类从内置档案补齐 className@version / databaseType。
        // 就近覆盖：驱动描述符已显式声明的优先，否则取档案默认。
        String systemType = endpointConfig == null ? null : endpointConfig.getSystemType();
        com.omni.framework.mucp.profile.BuiltinProfiles.Profile profile =
                com.omni.framework.mucp.profile.BuiltinProfiles.of(systemType);
        if (profile != null) {
            if (options.get("driverClass") == null && profile.getDriverClass() != null) {
                options.put("driverClass", profile.getDriverClass());
            }
            if (options.get("databaseType") == null && "database".equals(profile.getFamily())) {
                options.put("databaseType", systemType);
            }
            if (options.get("driverVersion") == null && profile.getDriverVersion() != null) {
                options.put("driverVersion", profile.getDriverVersion());
            }
        }
        ConnectorConfig connectorConfig = new ConnectorConfig(config.isMock(), config.getRequestTimeoutMs(), options);
        // 授权策略就近覆盖：端点显式覆盖 > 驱动描述符 > 内置小类档案默认
        String strategyId = endpointConfig != null && endpointConfig.getAuthStrategy() != null
                ? endpointConfig.getAuthStrategy() : driver.getAuthStrategy();
        if (strategyId == null && profile != null) {
            strategyId = profile.getAuthStrategy();
        }
        if (strategyId != null) {
            AuthStrategy strategy = authStrategyRegistry.get(strategyId);
            if (strategy != null) {
                connectorConfig.setAuthStrategy(strategy);
                LOG.info("auth strategy bound driver={} strategy={}", driver.getId(), strategy.id());
            }
        }
        return connectorConfig;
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
        String driverKey = driverBySession.remove(sessionId);
        if (connection != null && driverKey != null) {
            MucpDriver driver = driverRegistry.getByKey(driverKey);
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
