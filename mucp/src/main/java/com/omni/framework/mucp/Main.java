package com.omni.framework.mucp;

import com.omni.framework.mucp.builder.MucpSessionBuilder;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHandoff;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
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
import java.util.Properties;

/**
 * MUCP 命令行入口：走 MucpSessionBuilder 一条线。
 *
 * <pre>
 *   MucpSessionBuilder.build(url, props)
 *     → MucpConnectorBuilder（五步 PARSE/PROBE/VERIFY/LOAD/CONNECT）
 *       → MucpDriverManager.getConnection → MucpDriver.getConnection（建连 + 授权）
 *     → MucpSessionManager.open(connection)
 * </pre>
 *
 * <pre>
 * java -jar target/mucp-*-exec.jar                 # 内置目录 + 内置演示端点（mock）
 * java -jar target/mucp-*-exec.jar --brief         # 只打印阶段摘要
 * java -jar target/mucp-*-exec.jar config/mucp-test.yml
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
        out(" 唯一入口 MucpSessionBuilder.build(url, props)  →  建连五步内化  →  活连接 + 会话");
        line('=');

        MucpConfig config = YamlConfigLoader.loadBase("classpath:" + YamlConfigLoader.BUILTIN_CATALOG);
        if (new File(configPath).isFile()) {
            config = YamlConfigLoader.load(configPath);
            out(" 配置来源: " + configPath + "（覆盖内置目录）");
        } else {
            YamlConfigLoader.applyRaw(config, demoOverlay());
            YamlConfigLoader.finish(config);
            out(" 配置来源: classpath:mucp-default.yml + 内置演示端点（占位凭证）");
        }
        out(" 运行模式: " + (config.isMock() ? "MOCK 全流程模拟（不联网）" : "LIVE 真实目标连接"));
        out(" 目录规模: 连接器 " + config.getCatalog().connectors().size()
                + " 个 / 驱动 " + config.getCatalog().drivers().size()
                + " 个 / 端口冲突 " + config.getCatalog().ambiguousPorts().size() + " 处（需显式指定 system）");

        ConnectorRegistry registry = new ServiceLoaderConnectorRegistry();
        out("");
        out("[连接器] ServiceLoader 发现 " + registry.all().size()
                + " 个（新增实现类 + SPI 注册即可扩展）:");
        for (ConnectorSpi connector : registry.all()) {
            out("  - " + connector.id() + "  protocols=" + connector.protocols());
        }

        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        int total = config.getResolved().size();
        int success = 0;
        int failed = 0;
        int index = 0;

        for (Map.Entry<String, ResolvedEndpoint> entry : config.getResolved().entrySet()) {
            index++;
            ResolvedEndpoint resolved = entry.getValue();
            out("");
            line('-');
            out("[" + index + "/" + total + "] " + entry.getKey() + "  "
                    + resolved.getConnectorId() + "/" + resolved.getSystemKey()
                    + "  " + resolved.getHost() + ":" + resolved.getPort()
                    + "  protocol=" + resolved.getProtocol()
                    + "  driver=" + resolved.getMucpDriverId());
            out("  PARSE     driverClass=" + (resolved.getDriverClassName() == null
                            ? "(驱动内置默认)" : resolved.getDriverClassName())
                    + "  auth=" + resolved.getAuth()
                    + "  sources=" + resolved.getSources());
            long started = System.currentTimeMillis();
            try {
                MucpSession session = builder.build(urlOf(resolved), propsOf(resolved));
                MucpConnector connection = session.getConnection();
                out("  PROBE     systemType=" + session.getSystemType()
                        + "  protocol=" + resolved.getProtocol()
                        + "  connector=" + session.getConnector()
                        + "  capabilities=" + connection.capabilities());
                out("  VERIFY    driver signature OK");
                out("  LOAD      driver=" + resolved.getMucpDriverId() + "  loaded=true");
                out("  CONNECT   建连即授权 scheme=" + session.getAuthScheme()
                        + "  tokenRef=" + session.getAuthTokenRef() + "（无独立授权步骤）");
                out("  SESSION   " + session.getSessionId() + "  expiresAt=" + session.getExpiresAt());

                // HANDOFF 属于上层应用：拿到活连接后自行移交
                CapabilityHandoff handoff = config.handoffBridge().handoff(session,
                        new CapabilityHint(session.getSystemType(), resolved.getConnectorId(),
                                connection.capabilities()));
                out("  HANDOFF   " + handoff.getMcpServer()
                        + "  capabilities=" + handoff.getCapabilities());

                // 数据面：直接用活连接执行一次能力
                String capability = capabilityFor(resolved.getConnectorId());
                if (capability == null) {
                    failed++;
                    out("  ERROR     未知连接器能力映射: " + resolved.getConnectorId());
                } else {
                    CapabilityInvocation invocation = connection.invoke(capability,
                            paramsFor(resolved.getConnectorId(), resolved));
                    out("  INVOKE    " + capability + "  success=" + invocation.isSuccess()
                            + "  elapsedMs=" + invocation.getElapsedMs()
                            + "  data=" + shortJson(JsonUtil.write(invocation.getData())));
                    connection.close();
                    success++;
                }
                out("  ELAPSED   " + (System.currentTimeMillis() - started) + "ms");
                if (!brief) {
                    out("  --- 说明: 建连五步与授权已内化到 Builder/Driver，上层只拿到活连接 ---");
                }
            } catch (MucpException e) {
                failed++;
                out("  ERROR     " + JsonUtil.write(e.toErrorEnvelope()));
            }
        }

        builder.sessionManager().closeAll();
        out("");
        line('=');
        out(" 汇总: 成功 " + success + " / " + total + "，失败 " + failed + "，活动会话已全部回收");
        line('=');
    }

    /** 由解析结果还原 mucp URL：系统小类 + host + port + 库名。 */
    private static String urlOf(ResolvedEndpoint resolved) {
        StringBuilder url = new StringBuilder("mucp:");
        url.append(resolved.getSystemKey()).append("://").append(resolved.getHost());
        if (resolved.getPort() != null) {
            url.append(':').append(resolved.getPort());
        }
        if (resolved.getSubsystem() != null && !resolved.getSubsystem().trim().isEmpty()) {
            url.append('/').append(resolved.getSubsystem());
        }
        return url.toString();
    }

    /** 解析结果里无法塞进 URL 的差异（驱动 / 认证 / 凭证）通过 props 传。 */
    private static Properties propsOf(ResolvedEndpoint resolved) {
        Properties props = new Properties();
        put(props, "credential", resolved.getCredentialRef());
        put(props, "driver", resolved.getMucpDriverId());
        put(props, "auth", resolved.getAuth());
        return props;
    }

    private static void put(Properties props, String key, String value) {
        if (value != null && !value.trim().isEmpty()) {
            props.setProperty(key, value);
        }
    }

    /** 内置演示端点：四类各一个，只写 system + 凭证引用，其余由目录补齐。 */
    private static Map<String, Object> demoOverlay() {
        Map<String, Object> root = new LinkedHashMap<String, Object>();

        Map<String, Object> endpoints = new LinkedHashMap<String, Object>();
        endpoints.put("github", endpoint("web-connector", "github", null, "vault://demo/github"));
        endpoints.put("mysql_demo", endpoint("database-connector", "mysql", "127.0.0.1", "vault://demo/mysql"));
        endpoints.put("ssh_demo", endpoint("ssh-connector", "linux", "127.0.0.1", "vault://demo/ssh"));
        endpoints.put("mail_demo", endpoint("mail-connector", "mail-163", null, "vault://demo/mail"));
        root.put("endpoints", endpoints);

        Map<String, Object> credentials = new LinkedHashMap<String, Object>();
        for (String key : new String[]{"github", "mysql", "ssh", "mail"}) {
            credentials.put(key, credentials());
        }
        root.put("credentials", credentials);
        return root;
    }

    private static Map<String, Object> endpoint(String connector, String system, String host,
                                               String credential) {
        Map<String, Object> values = new LinkedHashMap<String, Object>();
        values.put("connector", connector);
        values.put("system", system);
        if (host != null) {
            values.put("host", host);
        }
        values.put("credential", credential);
        return values;
    }

    private static Map<String, Object> credentials() {
        Map<String, Object> values = new LinkedHashMap<String, Object>();
        values.put("type", "PASSWORD");
        values.put("username", "<YOUR_USER>");
        values.put("secret", "<YOUR_SECRET>");
        return values;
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

    private static Map<String, String> paramsFor(String connectorId, ResolvedEndpoint resolved) {
        Map<String, String> params = new LinkedHashMap<String, String>();
        if ("web-connector".equals(connectorId)) {
            params.put("url", resolved.getHomeUrl());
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
}
