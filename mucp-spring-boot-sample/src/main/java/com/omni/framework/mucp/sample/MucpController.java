package com.omni.framework.mucp.sample;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.builder.MucpSessionBuilder;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.message.CapabilityHandoff;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.sample.service.DemoScenarioService;
import com.omni.framework.mucp.sample.service.FingerprintProbeService;
import com.omni.framework.mucp.sample.service.MucpCapabilityService;
import com.omni.framework.mucp.sample.service.V2CasDemoService;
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
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 把 MUCP 的目录、端点解析、会话构建与能力执行暴露为可直接调用的 HTTP 接口。
 *
 * <p>所有建连都走 {@link MucpSessionBuilder}（唯一入口）：URL + props 进，会话 + 活连接出。
 * 诊断类接口（/catalog、/endpoints、/drivers、/fingerprints）读的是启动时已经算好并校验过的结果，
 * 不重新推断——配置错在启动期就该失败。</p>
 */
@RestController
public class MucpController {

    private final MucpSessionBuilder sessionBuilder;
    private final MucpConfig config;
    private final DriverRegistry driverRegistry;
    private final MucpCapabilityService capabilityService;
    private final DemoScenarioService demoScenarioService;
    private final FingerprintProbeService fingerprintProbeService;
    private final V2CasDemoService v2CasDemoService;
    private final JdbcTemplate jdbc;
    private final Map<String, String> sessionsByKey = new ConcurrentHashMap<String, String>();

    public MucpController(MucpSessionBuilder sessionBuilder, MucpConfig config, DriverRegistry driverRegistry,
                          MucpCapabilityService capabilityService, DemoScenarioService demoScenarioService,
                          FingerprintProbeService fingerprintProbeService, V2CasDemoService v2CasDemoService,
                          JdbcTemplate jdbc) {
        this.sessionBuilder = sessionBuilder;
        this.config = config;
        this.driverRegistry = driverRegistry;
        this.capabilityService = capabilityService;
        this.demoScenarioService = demoScenarioService;
        this.fingerprintProbeService = fingerprintProbeService;
        this.v2CasDemoService = v2CasDemoService;
        this.jdbc = jdbc;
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
        for (Map.Entry<String, EndpointFacts> entry : config.getFacts().entrySet()) {
            items.put(entry.getKey(), entry.getValue().toMap());
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("mock", config.runtime().isMock());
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

    /** connect：按配置端点建会话（PARSE/RESOLVE 在启动期完成，建连只走 PROBE→CONNECT），并把结果摘要返回。 */
    @PostMapping("/mucp/connect")
    public Map<String, Object> connect(@RequestParam String key) {
        EndpointFacts resolved = config.fact(key);
        if (resolved == null) {
            throw new IllegalArgumentException("未配置的 endpoint key: " + key);
        }
        long started = System.currentTimeMillis();
        MucpSession session = sessionBuilder.build(resolved);
        MucpConnection connection = session.connection();
        sessionsByKey.put(key, session.getSessionId());
        audit(key, resolved);

        // HANDOFF 属于上层应用：拿到活连接后自行移交 MCP Adapter
        CapabilityHandoff handoff = config.handoffBridge().handoff(session,
                new CapabilityHint(session.getSystemType(), resolved.getConnectorId(),
                        connection.statement().capabilities()));

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("connector", resolved.getConnectorId());
        body.put("system", resolved.getSystemKey());
        body.put("protocol", resolved.getProtocol());
        body.put("homeUrl", resolved.getHomeUrl());
        body.put("mucpDriver", resolved.getDriverId());
        body.put("driverClass", resolved.getDriverClassName());
        body.put("auth", session.getAuthScheme());
        body.put("tokenRef", session.getAuthTokenRef());
        body.put("sessionId", session.getSessionId());
        body.put("mcpServer", handoff.getMcpServer());
        body.put("capabilities", handoff.getCapabilities());
        body.put("sources", resolved.getSources());
        body.put("elapsedMs", System.currentTimeMillis() - started);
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
        CapabilityInvocation invocation = sessionBuilder.session(sessionId).invoke(capability, params);
        return invocationBody(invocation);
    }

    // ===== JDBC 式门面：一行 build(url)，无需 key =====

    /**
     * JDBC 式取连接：mucp:协议//host:port/db?参数 或 host:port 裸端点。
     * 底层探测 + 七阶段模板 + DriverManager 匹配真实驱动，返回 sessionId 供后续 invoke。
     */
    @PostMapping("/mucp/jdbc/connect")
    public Map<String, Object> jdbcConnect(@RequestParam String url,
                                           @RequestParam(required = false) String credential) {
        Properties props = new Properties();
        if (credential != null && !credential.trim().isEmpty()) {
            props.setProperty("credential", credential);
        }
        MucpSession session = sessionBuilder.build(url, props);
        MucpConnection connection = session.connection();
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("sessionId", session.getSessionId());
        body.put("systemType", connection.systemType());
        body.put("connector", connection.connectorType());
        body.put("auth", session.getAuthScheme());
        body.put("tokenRef", session.getAuthTokenRef());
        body.put("url", url);
        return body;
    }

    /** JDBC 式执行能力：只传 sessionId + capability，不再传密钥与连接器。 */
    @PostMapping("/mucp/jdbc/invoke/{sessionId}")
    public Map<String, Object> jdbcInvoke(@PathVariable String sessionId,
                                          @RequestParam String capability,
                                          @RequestParam Map<String, String> allParams) {
        Map<String, String> params = new LinkedHashMap<String, String>(allParams);
        params.remove("capability");
        CapabilityInvocation invocation = sessionBuilder.session(sessionId).invoke(capability, params);
        return invocationBody(invocation);
    }

    // ===== 测试页面：四类场景，输入用户名密码即可认证并返回数据 =====

    /** 场景元数据：公共地址预设、演示账号、能力参数名由服务端下发，页面不写死。 */
    @GetMapping("/mucp/demo/scenarios")
    public Map<String, Object> demoScenarios() {
        return demoScenarioService.scenarios();
    }

    /** 跑一次场景：明文密码只存在于本次请求，不进 URL / 会话输出 / 审计。 */
    @PostMapping("/mucp/demo/run")
    public Map<String, Object> demoRun(@RequestParam String scenario,
                                       @RequestParam(required = false) String address,
                                       @RequestParam(required = false) String username,
                                       @RequestParam(required = false) String password,
                                       @RequestParam(required = false) String param) {
        return demoScenarioService.run(scenario, address, username, password, param);
    }

    @PostMapping("/mucp/demo/close")
    public Map<String, Object> demoClose(@RequestParam String scenario) {
        return demoScenarioService.close(scenario);
    }

    /** 改演示密码：空 password 恢复内置默认值。仅供演示页使用。 */
    @PostMapping("/mucp/demo/password")
    public Map<String, Object> demoPassword(@RequestParam String scenario,
                                            @RequestParam(required = false) String password) {
        return demoScenarioService.setPassword(scenario, password);
    }

    // ===== v2 架构演示：AuthFlow 状态机 + CAS 单点登录（纯 HTTP）=====

    /** v2 CAS 场景元数据：协议、演示账号、六步流程、扩展点。 */
    @GetMapping("/mucp/v2/cas/scenario")
    public Map<String, Object> v2CasScenario() {
        return v2CasDemoService.describe();
    }

    /** 跑一次 v2 CAS 认证：prepare→challenge→verify，返回逐步 trace 与受保护页面数据。 */
    @PostMapping("/mucp/v2/cas/run")
    public Map<String, Object> v2CasRun(@RequestParam(required = false) String username,
                                        @RequestParam(required = false) String password) {
        return v2CasDemoService.run(username, password, false);
    }

    // ===== 指纹识别：公共目标 → 探测 → 凭证建连 → 通用能力调用 =====

    /** 四类常见公共地址与端口，页面从接口读取。 */
    @GetMapping("/mucp/probe/targets")
    public Map<String, Object> probeTargets() {
        return fingerprintProbeService.targets();
    }

    /** 探测：目录解析 + 指纹证据 + 可达性，返回完整系统信息与逐条依据。 */
    @PostMapping("/mucp/probe")
    public Map<String, Object> probe(@RequestParam String address) {
        return fingerprintProbeService.probe(address);
    }

    /** 探测成功后用提交的凭证建连，返回 sessionId 与连接器声明的能力。 */
    @PostMapping("/mucp/probe/connect")
    public Map<String, Object> probeConnect(@RequestParam String address,
                                            @RequestParam(required = false) String username,
                                            @RequestParam(required = false) String password,
                                            @RequestParam(required = false) String params) {
        return fingerprintProbeService.connect(address, username, password, params);
    }

    /** 通用能力调用：sessionId + capability + 任意业务参数。 */
    @PostMapping("/mucp/probe/invoke")
    public Map<String, Object> probeInvoke(@RequestParam String sessionId,
                                           @RequestParam String capability,
                                           @RequestParam Map<String, String> allParams) {
        Map<String, String> params = new LinkedHashMap<String, String>(allParams);
        params.remove("sessionId");
        params.remove("capability");
        return fingerprintProbeService.invoke(sessionId, capability, params);
    }

    /** 关闭探测页建立的会话。 */
    @PostMapping("/mucp/probe/close")
    public Map<String, Object> probeClose(@RequestParam String sessionId) {
        return fingerprintProbeService.close(sessionId);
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

    private void audit(String key, EndpointFacts resolved) {
        jdbc.update("INSERT INTO mucp_connect_audit (endpoint_key, connector, system_key, mucp_driver) "
                        + "VALUES (?, ?, ?, ?)",
                key, resolved.getConnectorId(), resolved.getSystemKey(), resolved.getDriverId());
    }

    private static Map<String, Object> wrap(Map<String, Object> data) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("success", true);
        body.put("data", data);
        return body;
    }

    private static Map<String, Object> invocationBody(CapabilityInvocation invocation) {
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

    @GetMapping("/mucp/session/{sessionId}")
    public MucpSession session(@PathVariable String sessionId) {
        return sessionBuilder.sessionManager().get(sessionId);
    }

    @DeleteMapping("/mucp/session/{key}")
    public Map<String, Object> close(@PathVariable String key) {
        String sessionId = sessionsByKey.remove(key);
        if (sessionId != null) {
            sessionBuilder.sessionManager().close(sessionId);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("closed", sessionId != null);
        return body;
    }

    @PostMapping("/mucp/closeAll")
    public Map<String, Object> closeAll() {
        sessionBuilder.sessionManager().closeAll();
        sessionsByKey.clear();
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("closed", true);
        return body;
    }

    @PreDestroy
    public void shutdown() {
        sessionBuilder.sessionManager().closeAll();
        sessionsByKey.clear();
    }
}
