package com.omni.framework.mucp;

import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHandoff;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectRequest;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;
import com.omni.framework.mucp.util.JsonUtil;
import com.omni.framework.mucp.util.YamlConfigLoader;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MUCP 测试入口：跑通 Probe → Resolve → Verify → Auth → Session → Handoff 全链路。
 *
 * <pre>
 * java -jar target/mucp-1.0.0-exec.jar                 # mock 全流程
 * java -jar target/mucp-1.0.0-exec.jar --brief         # 只打印阶段摘要
 * java -jar target/mucp-1.0.0-exec.jar config/mucp-test.yml  # 真实账号模式
 * </pre>
 */
public final class Main {

    private static final String VERSION = "1.0.0";

    private Main() {
    }

    public static void main(String[] args) {
        // 统一输出为 UTF-8，避免 Windows 终端中文乱码
        try {
            System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8"));
            System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, "UTF-8"));
        } catch (UnsupportedEncodingException e) {
            // JVM 必然支持 UTF-8
        }

        String configPath = "config/mucp-test.yml";
        boolean brief = false;
        for (String arg : args) {
            if ("--brief".equals(arg)) {
                brief = true;
            } else if (!arg.startsWith("--")) {
                configPath = arg;
            }
        }

        line('=');
        out(" MUCP Runtime " + VERSION + "  |  Model Unified Connection Protocol");
        out(" 统一接入控制面 · Probe / Resolve / Verify / Auth / Session / Handoff");
        line('=');

        RuntimeConfig config;
        if (new File(configPath).isFile()) {
            config = YamlConfigLoader.load(configPath);
            out(" 配置来源: " + configPath);
        } else {
            config = YamlConfigLoader.loadFromClasspath("mucp-default.yml");
            out(" 配置来源: classpath:mucp-default.yml (内置真实端点 + 占位凭证)");
        }
        out(" 运行模式: " + (config.isMock() ? "MOCK 全流程模拟（不联网）" : "LIVE 真实目标连接"));

        ConnectorRegistry registry = new ServiceLoaderConnectorRegistry();
        out("");
        out("[连接器] ServiceLoader 发现 " + registry.all().size()
                + " 个（新增实现类 + SPI 注册即可扩展）:");
        for (MucpConnector connector : registry.all()) {
            out("  - " + connector.id() + "  protocols=" + connector.protocols()
                    + "  systemTypes=" + connector.systemTypes());
        }

        MucpRuntime runtime = MucpRuntime.create(config);
        int total = config.getEndpoints().size();
        int success = 0;
        int failed = 0;
        int index = 0;

        for (Map.Entry<String, RuntimeConfig.EndpointConfig> entry : config.getEndpoints().entrySet()) {
            index++;
            RuntimeConfig.EndpointConfig ec = entry.getValue();
            out("");
            line('-');
            out("[" + index + "/" + total + "] " + entry.getKey() + "  "
                    + ec.getEndpoint() + ":" + ec.getPort() + "  systemType=" + ec.getSystemType()
                    + "  driver=" + ec.driverRef());
            try {
                ConnectRequest request = new ConnectRequest(
                        ec.getEndpoint(), ec.getPort(), ec.credentialRef(), ec.driverRef());
                MucpResult result = runtime.connect(request);

                SystemDescriptor descriptor = result.getDescriptor();
                out("  PROBE     systemType=" + descriptor.getSystemType()
                        + "  protocol=" + descriptor.getProtocol()
                        + "  confidence=" + descriptor.getConfidence()
                        + "  banner=" + descriptor.getBanner());
                ConnectorManifest manifest = result.getManifest();
                out("  RESOLVE   connector=" + manifest.getId() + "@" + manifest.getVersion()
                        + "  protocols=" + manifest.getProtocols()
                        + "  systemTypes=" + manifest.getSystemTypes());
                out("  VERIFY    manifest OK | driver signature OK | permissions=" + manifest.getPermissions());
                out("  AUTH      scheme=" + result.getAuthResult().getAuthScheme()
                        + "  tokenRef=" + result.getAuthResult().getTokenRef() + "（凭证已脱敏）");
                MucpSession session = result.getSession();
                out("  SESSION   " + session.getSessionId() + "  expiresAt=" + session.getExpiresAt());
                CapabilityHandoff handoff = result.getHandoff();
                out("  HANDOFF   " + handoff.getMcpServer()
                        + "  capabilities=" + handoff.getCapabilities());

                // 数据面：用刚建立的会话真正执行一次能力，输出返回结果
                String capability = capabilityFor(manifest.getId());
                if (capability != null) {
                    CapabilityInvocation invocation = runtime.invoke(session.getSessionId(),
                            capability, paramsFor(manifest.getId(), ec));
                    out("  INVOKE    " + capability + "  success=" + invocation.isSuccess()
                            + "  elapsedMs=" + invocation.getElapsedMs()
                            + "  data=" + shortJson(JsonUtil.write(invocation.getData())));
                } else {
                    failed++;
                    out("  ERROR     未知连接器能力映射: " + manifest.getId());
                }
                out("  ELAPSED   " + result.getElapsedMs() + "ms");

                if (!brief) {
                    out("  --- 控制面消息 trace (" + result.getTrace().size() + ") ---");
                    for (String message : result.getTrace()) {
                        out("  " + message);
                    }
                }
                success++;
            } catch (MucpException e) {
                failed++;
                out("  ERROR     " + JsonUtil.write(e.toErrorEnvelope()));
            }
        }

        runtime.closeAll();
        out("");
        line('=');
        out(" 汇总: 成功 " + success + " / " + total + "，失败 " + failed + "，活动会话已全部回收");
        line('=');
    }

    private static void line(char c) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < 70; i++) {
            builder.append(c);
        }
        out(builder.toString());
    }

    private static void out(String text) {
        System.out.println(text);
    }

    private static String capabilityFor(String connectorId) {
        if ("web-connector".equals(connectorId)) {
            return "fetchPage";
        }
        if ("database-connector".equals(connectorId)) {
            return "query";
        }
        if ("ssh-connector".equals(connectorId)) {
            return "exec";
        }
        if ("mail-connector".equals(connectorId)) {
            return "listMessages";
        }
        return null;
    }

    private static Map<String, String> paramsFor(String connectorId, RuntimeConfig.EndpointConfig ec) {
        Map<String, String> params = new LinkedHashMap<String, String>();
        if ("web-connector".equals(connectorId)) {
            String url = ec.getHomeUrl();
            if (url == null || url.isEmpty()) {
                String protocol = ec.getPort() == 443 ? "https" : "http";
                url = protocol + "://" + ec.getEndpoint() + ":" + ec.getPort();
            }
            params.put("url", url);
        } else if ("database-connector".equals(connectorId)) {
            params.put("sql", "SELECT 1 AS ok");
        } else if ("ssh-connector".equals(connectorId)) {
            params.put("command", "echo mucp-ok");
        } else if ("mail-connector".equals(connectorId)) {
            params.put("folder", "INBOX");
            params.put("limit", "3");
        }
        return params;
    }

    private static String shortJson(String json) {
        return json == null ? "" : (json.length() <= 160 ? json : json.substring(0, 160) + "...");
    }

    private static String abbreviate(String value) {
        if (value == null || value.length() <= 16) {
            return value;
        }
        return value.substring(0, 16) + "...";
    }
}
