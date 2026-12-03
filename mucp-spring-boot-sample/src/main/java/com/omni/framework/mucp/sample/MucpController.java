package com.omni.framework.mucp.sample;

import com.omni.framework.mucp.MucpResult;
import com.omni.framework.mucp.MucpRuntime;
import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.builder.McpSessionBuilder;
import com.omni.framework.mucp.connection.MucpConnection;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectRequest;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
import com.omni.framework.mucp.sample.service.MucpCapabilityService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 把 MUCP 的目录、端点解析、connect / invoke / session 暴露为可直接调用的 HTTP 接口。
 *
 * <p>诊断类接口（/catalog、/endpoints、/drivers、/fingerprints）读的都是启动时
 * 已经算好并校验过的结果，不重新推断——配置错在启动期就该失败。</p>
 */
@RestController
public class MucpController {

    private final MucpRuntime runtime;
    private final RuntimeConfig config;
    private final DriverRegistry driverRegistry;
    private final MucpCapabilityService capabilityService;
    private final JdbcTemplate jdbc;
    private final McpSessionBuilder sessionBuilder;
    private final Map<String, String> sessionsByKey = new ConcurrentHashMap<String, String>();
    private final Map<String, MucpConnection> jdbcStyleConnections = new ConcurrentHashMap<String, MucpConnection>();

    public MucpController(MucpRuntime runtime, RuntimeConfig config, DriverRegistry driverRegistry,
                          MucpCapabilityService capabilityService, JdbcTemplate jdbc,
                          McpSessionBuilder sessionBuilder) {
        this.runtime = runtime;
        this.config = config;
        this.driverRegistry = driverRegistry;
        this.capabilityService = capabilityService;
        this.jdbc = jdbc;
        this.sessionBuilder = sessionBuilder;
    }

    /** 目录：连接器 → 型号（协议/端口/授权/版本段）。 */
    @GetMapping("/mucp/catalog")
    public Map<String, Object> catalog() {
        MucpCatalog catalog = config.getCatalog();
        List<Map<String, Object>> connectors = new ArrayList<Map<String, Object>>();
        for (MucpCatalog.Connector connector : catalog.connectors()) {
            List<Map<String, Object>> systems = new ArrayList<Map<String, Object>>();
            for (MucpCatalog.System system : connector.getSystems().values()) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("system", system.getKey());
                item.put("protocol", system.getProtocol());
                item.put("ports", system.getPorts());
                item.put("host", system.getHost());
                item.put("auth", system.getAuth());
                List<Map<String, Object>> bands = new ArrayList<Map<String, Object>>();
                for (MucpCatalog.Band band : system.getVersions()) {
                    Map<String, Object> bandItem = new LinkedHashMap<String, Object>();
                    bandItem.put("range", band.getRange());
                    bandItem.put("class", band.getClassName());
                    bands.add(bandItem);
                }
                item.put("versions", bands);
                systems.add(item);
            }
            Map<String, Object> node = new LinkedHashMap<String, Object>();
            node.put("connector", connector.getId());
            node.put("defaultSystem", connector.getDefaultSystem());
            node.put("systems", systems);
            connectors.add(node);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("connectors", connectors);
        body.put("ambiguousPorts", catalog.ambiguousPorts());
        return body;
    }

    /** 端点：每个端点的最终生效值 + 字段来源（user / probe / catalog）。 */
    @GetMapping("/mucp/endpoints")
    public Map<String, Object> endpoints() {
        Map<String, Object> items = new LinkedHashMap<String, Object>();
        for (Map.Entry<String, ResolvedEndpoint> entry : config.getResolved().entrySet()) {
            items.put(entry.getKey(), entry.getValue().toMap());
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("mock", config.isMock());
        body.put("configPath", config.getConfigPath());
        body.put("endpoints", items);
        return body;
    }

    /** 驱动：身份是 id，没有版本；connector 定义时绑定。 */
    @GetMapping("/mucp/drivers")
    public Map<String, Object> drivers() {
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
        for (DriverDescriptor descriptor : driverRegistry.descriptors()) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", descriptor.getId());
            item.put("connector", descriptor.getConnectorId());
            item.put("class", descriptor.getClassName());
            item.put("source", descriptor.getSource());
            item.put("default", descriptor.isDefaultDriver());
            item.put("options", descriptor.getOptions());
            items.add(item);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("drivers", items);
        return body;
    }

    /** 指纹：端口 → 型号归属（含上层覆盖后的结果）。 */
    @GetMapping("/mucp/fingerprints")
    public Map<String, Object> fingerprints(@RequestParam int port) {
        MucpCatalog catalog = config.getCatalog();
        MucpCatalog.PortBinding binding = catalog.portIndex().get(port);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("port", port);
        body.put("unsupported", catalog.fingerprints().unsupportedHint(port));
        if (binding != null) {
            body.put("connector", binding.getConnectorId());
            body.put("system", binding.getSystemKey());
            body.put("protocol", binding.getProtocol());
            body.put("source", "portIndex");
            return body;
        }
        Object rule = portRuleOf(catalog, port);
        if (rule != null) {
            body.put("source", "rule");
            body.put("rule", rule);
            return body;
        }
        body.put("source", "unknown");
        return body;
    }

    private Object portRuleOf(MucpCatalog catalog, int port) {
        com.omni.framework.mucp.catalog.Fingerprints.PortRule rule = catalog.fingerprints().portRule(port);
        if (rule == null) {
            return null;
        }
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        item.put("name", rule.getName());
        item.put("connector", rule.getConnector());
        item.put("system", rule.getSystem());
        item.put("protocol", rule.getProtocol());
        item.put("confidence", rule.getConfidence());
        return item;
    }

    /** connect：PROBE → RESOLVE → VERIFY → AUTH → SESSION → HANDOFF。 */
    @PostMapping("/mucp/connect")
    public Map<String, Object> connect(@RequestParam String key) {
        ResolvedEndpoint resolved = config.resolved(key);
        if (resolved == null) {
            throw new IllegalArgumentException("未配置的 endpoint key: " + key);
        }
        ConnectRequest request = new ConnectRequest();
        request.setEndpointKey(key);
        request.setCredentialRef(resolved.getCredentialRef());
        MucpResult result = runtime.connect(request);
        sessionsByKey.put(key, result.getSession().getSessionId());
        audit(key, resolved);

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("requestId", result.getRequestId());
        body.put("connector", resolved.getConnectorId());
        body.put("system", resolved.getSystemKey());
        body.put("protocol", result.getDescriptor().getProtocol());
        body.put("mucpDriver", resolved.getMucpDriverId());
        body.put("driverClass", resolved.getDriverClassName());
        body.put("auth", result.getAuthResult().getAuthScheme());
        body.put("tokenRef", result.getAuthResult().getTokenRef());
        body.put("sessionId", result.getSession().getSessionId());
        body.put("mcpServer", result.getHandoff().getMcpServer());
        body.put("capabilities", result.getHandoff().getCapabilities());
        body.put("sources", resolved.getSources());
        body.put("traceSize", result.getTrace().size());
        body.put("elapsedMs", result.getElapsedMs());
        return body;
    }

    /** invoke：用 connect 得到的会话执行数据面能力。 */
    @PostMapping("/mucp/invoke/{key}")
    public Map<String, Object> invoke(@PathVariable String key,
                                      @RequestParam String capability,
                                      @RequestParam Map<String, String> allParams) {
        String sessionId = sessionsByKey.get(key);
        if (sessionId == null) {
            throw new IllegalStateException("端点尚未 connect: " + key);
        }
        Map<String, String> params = new LinkedHashMap<String, String>(allParams);
        params.remove("capability");
        CapabilityInvocation invocation = runtime.invoke(sessionId, capability, params);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("sessionId", invocation.getSessionId());
        body.put("connectorId", invocation.getConnectorId());
        body.put("capability", invocation.getCapability());
        body.put("success", invocation.isSuccess());
        body.put("data", invocation.getData());
        body.put("error", invocation.getError());
        body.put("elapsedMs", invocation.getElapsedMs());
        return body;
    }

    // ===== JDBC 式门面：一行 build(url)，无需 key / sessionId =====

    /**
     * JDBC 式取连接：mucp:协议//host:port/db?参数 或 host:port 裸端点。
     * 底层探测 + 六步模板 + DriverManager 匹配真实驱动，返回活连接 id 供后续 invoke。
     */
    @PostMapping("/mucp/jdbc/connect")
    public Map<String, Object> jdbcConnect(@RequestParam String url,
                                           @RequestParam(required = false) String credential) {
        MucpConnection conn = sessionBuilder.build(url, credential);
        jdbcStyleConnections.put(conn.session().getSessionId(), conn);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("sessionId", conn.session().getSessionId());
        body.put("systemType", conn.systemType());
        body.put("connector", conn.connectorType());
        body.put("auth", conn.session().getAuthScheme());
        body.put("tokenRef", conn.session().getAuthTokenRef());
        body.put("url", url);
        return body;
    }

    /** JDBC 式执行能力：只传 sessionId + capability，不再传密钥与连接器。 */
    @PostMapping("/mucp/jdbc/invoke/{sessionId}")
    public Map<String, Object> jdbcInvoke(@PathVariable String sessionId,
                                          @RequestParam String capability,
                                          @RequestParam Map<String, String> allParams) {
        MucpConnection conn = jdbcStyleConnections.get(sessionId);
        if (conn == null) {
            throw new IllegalStateException("未找到 JDBC 式活连接: " + sessionId);
        }
        Map<String, String> params = new LinkedHashMap<String, String>(allParams);
        params.remove("capability");
        CapabilityInvocation invocation = conn.invoke(capability, params);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("sessionId", invocation.getSessionId());
        body.put("connectorId", invocation.getConnectorId());
        body.put("capability", invocation.getCapability());
        body.put("success", invocation.isSuccess());
        body.put("data", invocation.getData());
        body.put("error", invocation.getError());
        return body;
    }

    // ===== 四类语义化能力接口：控制器只解析参数并格式化响应 =====

    @GetMapping("/mucp/web/fetch")
    public Map<String, Object> fetchPage(@RequestParam String key,
                                         @RequestParam(required = false) String url) {
        return wrap(capabilityService.fetchPage(key, url).toMap());
    }

    @GetMapping("/mucp/db/query")
    public Map<String, Object> query(@RequestParam String key, @RequestParam String sql) {
        return wrap(capabilityService.query(key, sql).toMap());
    }

    @GetMapping("/mucp/ssh/exec")
    public Map<String, Object> exec(@RequestParam String key, @RequestParam String command) {
        return wrap(capabilityService.exec(key, command).toMap());
    }

    @GetMapping("/mucp/mail/list")
    public Map<String, Object> listMessages(@RequestParam String key,
                                            @RequestParam(required = false, defaultValue = "INBOX") String folder,
                                            @RequestParam(required = false, defaultValue = "5") int limit) {
        return wrap(capabilityService.listMessages(key, folder, limit).toMap());
    }

    /** 审计：每次 connect 落一行，证明 starter 与业务数据源共存（初始化顺序正确）。 */
    @GetMapping("/mucp/audit")
    public Map<String, Object> audit() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT endpoint_key, connector, system_key, mucp_driver FROM mucp_connect_audit "
                        + "ORDER BY id DESC");
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("rows", rows);
        return body;
    }

    private void audit(String key, ResolvedEndpoint resolved) {
        jdbc.update("INSERT INTO mucp_connect_audit (endpoint_key, connector, system_key, mucp_driver) "
                        + "VALUES (?, ?, ?, ?)",
                key, resolved.getConnectorId(), resolved.getSystemKey(), resolved.getMucpDriverId());
    }

    private static Map<String, Object> wrap(Map<String, Object> data) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("success", true);
        body.put("data", data);
        return body;
    }

    @GetMapping("/mucp/session/{sessionId}")
    public MucpSession session(@PathVariable String sessionId) {
        return runtime.getSession(sessionId);
    }

    @DeleteMapping("/mucp/session/{key}")
    public Map<String, Object> close(@PathVariable String key) {
        String sessionId = sessionsByKey.remove(key);
        if (sessionId != null) {
            runtime.close(sessionId);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("closed", sessionId != null);
        return body;
    }

    @PostMapping("/mucp/closeAll")
    public Map<String, Object> closeAll() {
        runtime.closeAll();
        sessionsByKey.clear();
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("closed", true);
        return body;
    }

    @PreDestroy
    public void shutdown() {
        for (MucpConnection conn : jdbcStyleConnections.values()) {
            conn.close();
        }
        jdbcStyleConnections.clear();
        runtime.closeAll();
    }
}
