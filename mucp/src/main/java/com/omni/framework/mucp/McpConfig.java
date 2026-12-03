package com.omni.framework.mucp;

import com.omni.framework.mucp.auth.AuthBroker;
import com.omni.framework.mucp.auth.ConfigCredentialVault;
import com.omni.framework.mucp.auth.DefaultAuthBroker;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.handoff.DefaultHandoffBridge;
import com.omni.framework.mucp.handoff.HandoffBridge;
import com.omni.framework.mucp.probe.DefaultProbeEngine;
import com.omni.framework.mucp.probe.ProbeEngine;
import com.omni.framework.mucp.resolver.ConnectorDownloader;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.ConnectorResolver;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;
import com.omni.framework.mucp.session.DefaultSessionManager;
import com.omni.framework.mucp.session.SessionManager;

/**
 * MCP 配置容器：运行期配置 + 全部注册器，由最顶层 Builder 持有。
 *
 * <p>这是"配置持有目录配置和注册器"的落点。上层只需构造一次 {@code McpConfig}，
 * 之后两个 Builder 都复用同一组注册表，不再各自 new。</p>
 */
public class McpConfig {

    private final RuntimeConfig runtime;
    private final ConnectorRegistry connectorRegistry;
    private final DriverRegistry driverRegistry;
    private final DefaultAuthStrategyRegistry authStrategyRegistry;
    private final ProbeEngine probeEngine;
    private final ConnectorResolver connectorResolver;
    private final AuthBroker authBroker;
    private final SessionManager sessionManager;
    private final HandoffBridge handoffBridge;

    /** 默认构造：纯 Java SE 场景，自行扫描 SPI 建注册表。 */
    public McpConfig(RuntimeConfig runtime) {
        this(runtime, new ServiceLoaderConnectorRegistry(),
                new DefaultDriverRegistry(runtime), null);
    }

    /** 可注入构造：Spring Boot 把注册表作为独立 Bean 管理。 */
    public McpConfig(RuntimeConfig runtime, ConnectorRegistry connectorRegistry,
                     DriverRegistry driverRegistry,
                     DefaultAuthStrategyRegistry authStrategyRegistry) {
        if (runtime == null) {
            throw new IllegalArgumentException("runtime 不能为空");
        }
        this.runtime = runtime;
        this.connectorRegistry = connectorRegistry == null
                ? new ServiceLoaderConnectorRegistry() : connectorRegistry;
        this.driverRegistry = driverRegistry == null
                ? new DefaultDriverRegistry(runtime) : driverRegistry;
        this.authStrategyRegistry = authStrategyRegistry == null
                ? new DefaultAuthStrategyRegistry(runtime) : authStrategyRegistry;
        ConnectorDownloader downloader = new ConnectorDownloader(this.connectorRegistry);
        this.probeEngine = new DefaultProbeEngine(this.connectorRegistry);
        this.connectorResolver = new ConnectorResolver(this.connectorRegistry, downloader);
        this.authBroker = new DefaultAuthBroker(new ConfigCredentialVault(runtime));
        this.sessionManager = new DefaultSessionManager(runtime);
        this.handoffBridge = new DefaultHandoffBridge(runtime);
    }

    public RuntimeConfig runtime() { return runtime; }
    public ConnectorRegistry connectorRegistry() { return connectorRegistry; }
    public DriverRegistry driverRegistry() { return driverRegistry; }
    public DefaultAuthStrategyRegistry authStrategyRegistry() { return authStrategyRegistry; }
    public ProbeEngine probeEngine() { return probeEngine; }
    public ConnectorResolver connectorResolver() { return connectorResolver; }
    public AuthBroker authBroker() { return authBroker; }
    public SessionManager sessionManager() { return sessionManager; }
    public HandoffBridge handoffBridge() { return handoffBridge; }

    /** 关闭所有外部类加载器与会话。 */
    public void close() {
        if (driverRegistry instanceof DefaultDriverRegistry) {
            ((DefaultDriverRegistry) driverRegistry).close();
        }
    }

    /** 供活连接释放底层句柄时回调：驱动 id → 关闭。 */
    public void closeConnection(String driverId, Connection connection) {
        if (driverId == null || connection == null) {
            return;
        }
        com.omni.framework.mucp.driver.MucpDriver driver = driverRegistry.driver(driverId);
        if (driver != null) {
            driver.close(connection);
        }
    }
}
