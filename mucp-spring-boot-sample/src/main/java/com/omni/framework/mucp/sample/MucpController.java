package com.omni.framework.mucp.sample;

import com.omni.framework.mucp.MucpResult;
import com.omni.framework.mucp.MucpRuntime;
import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectRequest;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.probe.FingerprintRule;
import com.omni.framework.mucp.probe.FingerprintTable;
import com.omni.framework.mucp.sample.service.MucpCapabilityService;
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

/** 把 MUCP 的 connect / invoke / session 暴露为可直接调用的 HTTP 接口。 */
@RestController
public class MucpController {

    private final MucpRuntime runtime;
    private final RuntimeConfig config;
    private final DriverRegistry driverRegistry;
    private final MucpCapabilityService capabilityService;
    private final Map<String, String> sessionsByKey = new ConcurrentHashMap<String, String>();

    public MucpController(MucpRuntime runtime, RuntimeConfig config, DriverRegistry driverRegistry,
                          MucpCapabilityService capabilityService) {
        this.runtime = runtime;
        this.config = config;
        this.driverRegistry = driverRegistry;
        this.capabilityService = capabilityService;
    }

    @GetMapping("/mucp/endpoints")
    public Map<String, Object> endpoints() {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("mock", config.isMock());
        body.put("configPath", config.getConfigPath());
        body.put("endpoints", config.getEndpoints());
        return body;
    }

    @GetMapping("/mucp/drivers")
    public Map<String, Object> drivers() {
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
        for (DriverDescriptor descriptor : driverRegistry.descriptors()) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", descriptor.getId());
            item.put("key", descriptor.key());
            item.put("className", descriptor.getClassName());
            item.put("connectorType", descriptor.getConnectorType());
            item.put("source", descriptor.getSource());
            item.put("version", descriptor.getVersion());
            item.put("priority", descriptor.getPriority());
            item.put("builtin", descriptor.isBuiltin());
            item.put("systemTypes", descriptor.getSystemTypes());
            item.put("authStrategy", descriptor.getAuthStrategy());
            items.add(item);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("drivers", items);
        return body;
    }

    /** 校验"上层配置覆盖内置指纹"：/mucp/fingerprints?port=443 应返回 confidence=99。 */
    @GetMapping("/mucp/fingerprints")
    public Map<String, Object> fingerprints(@RequestParam int port) {
        FingerprintTable table = FingerprintTable.defaults();
        table.addAll(config.getFingerprints());
        FingerprintRule rule = table.match(port);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        if (rule == null) {
            body.put("port", port);
            body.put("systemType", "unknown");
            return body;
        }
        body.put("port", port);
        body.put("name", rule.getName());
        body.put("systemType", rule.getSystemType());
        body.put("protocol", rule.getProtocol());
        body.put("confidence", rule.getConfidence());
        body.put("priority", rule.getPriority());
        return body;
    }

    /** connect：走完 PROBE → RESOLVE → VERIFY → AUTH → SESSION → HANDOFF。 */
    @PostMapping("/mucp/connect")
    public Map<String, Object> connect(@RequestParam String key) {
        RuntimeConfig.EndpointConfig endpoint = config.getEndpoints().get(key);
        if (endpoint == null) {
            throw new IllegalArgumentException("未配置的 endpoint key: " + key);
        }
        ConnectRequest request = new ConnectRequest(endpoint.getEndpoint(), endpoint.getPort(),
                endpoint.getCredentialRef(), endpoint.driverRef());
        MucpResult result = runtime.connect(request);
        sessionsByKey.put(key, result.getSession().getSessionId());

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("requestId", result.getRequestId());
        body.put("systemType", result.getDescriptor().getSystemType());
        body.put("protocol", result.getDescriptor().getProtocol());
        body.put("connector", result.getDescriptor().getConnector());
        body.put("connectorVersion", result.getDescriptor().getConnectorVersion());
        body.put("driverRef", endpoint.driverRef());
        body.put("manifestId", result.getManifest().getId());
        body.put("authScheme", result.getAuthResult().getAuthScheme());
        body.put("tokenRef", result.getAuthResult().getTokenRef());
        body.put("sessionId", result.getSession().getSessionId());
        body.put("mcpServer", result.getHandoff().getMcpServer());
        body.put("capabilities", result.getHandoff().getCapabilities());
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

    // ===== 四类语义化能力接口：控制器只解析参数并格式化响应，业务在 MucpCapabilityService =====

    /** Web：抓取已认证页面。 */
    @GetMapping("/mucp/web/fetch")
    public Map<String, Object> fetchPage(@RequestParam String key,
                                         @RequestParam(required = false) String url) {
        return wrap(capabilityService.fetchPage(key, url).toMap());
    }

    /** Database：执行查询 SQL。 */
    @GetMapping("/mucp/db/query")
    public Map<String, Object> query(@RequestParam String key, @RequestParam String sql) {
        return wrap(capabilityService.query(key, sql).toMap());
    }

    /** SSH：执行命令。 */
    @GetMapping("/mucp/ssh/exec")
    public Map<String, Object> exec(@RequestParam String key, @RequestParam String command) {
        return wrap(capabilityService.exec(key, command).toMap());
    }

    /** Mail：列出邮件。 */
    @GetMapping("/mucp/mail/list")
    public Map<String, Object> listMessages(@RequestParam String key,
                                            @RequestParam(required = false, defaultValue = "INBOX") String folder,
                                            @RequestParam(required = false, defaultValue = "5") int limit) {
        return wrap(capabilityService.listMessages(key, folder, limit).toMap());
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
        runtime.closeAll();
    }
}
