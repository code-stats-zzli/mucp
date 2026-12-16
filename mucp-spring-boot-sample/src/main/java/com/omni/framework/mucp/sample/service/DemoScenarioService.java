package com.omni.framework.mucp.sample.service;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.builder.MucpSessionBuilder;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.spec.EndpointSpec;
import com.omni.framework.mucp.url.MucpUrl;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 测试页面的四类场景：Web / Database / SSH / Mail。
 *
 * <p>页面只提交"场景 + 地址 + 用户名 + 密码 + 一个能力参数"，本服务负责：
 * 把提交的凭证注册成一次性凭证引用 → 走完整的 MUCP 建连骨架 → 调用能力 → 返回结果。
 * 明文密码不进 URL、不进会话输出、不写审计，用完即从临时凭证表移除。</p>
 *
 * <p>演示密码可页面改写并回写场景默认值；建连始终使用本次请求提交的凭证，
 * 不再拿一份硬编码密码做拦截——否则用户改了密码却永远走不到真实授权。</p>
 */
@Service
public class DemoScenarioService implements ApplicationListener<WebServerInitializedEvent> {

    private static final Pattern HOST_PORT = Pattern.compile(
            "^([^:/?#]+)(?::(\\d{1,5}))?(?:/([^?#]*))?$");

    private final MucpConfig config;
    private final MucpSessionBuilder sessionBuilder;
    private volatile int serverPort;
    private final Map<String, String> sessionsByScenario = new ConcurrentHashMap<String, String>();
    private final Map<String, Scenario> scenarios = new LinkedHashMap<String, Scenario>();

    public DemoScenarioService(MucpConfig config, MucpSessionBuilder sessionBuilder,
                               Environment environment) {
        this.config = config;
        this.sessionBuilder = sessionBuilder;
        // 固定端口时直接取配置；RANDOM_PORT 下 server.port=0，等 WebServerInitializedEvent 回填真实端口。
        String configured = environment.getProperty("server.port", "28080");
        this.serverPort = parsePort(configured, 28080);
        initScenarios();
    }

    /** 容器真正绑定端口后重建演示站点地址，避免 RANDOM_PORT 测试拿到 0。 */
    @Override
    public void onApplicationEvent(WebServerInitializedEvent event) {
        int port = event.getWebServer().getPort();
        if (port > 0 && port != serverPort) {
            synchronized (this) {
                serverPort = port;
                scenarios.clear();
                initScenarios();
            }
        }
    }

    private static int parsePort(String value, int fallback) {
        try {
            int port = Integer.parseInt(value == null ? "" : value.trim());
            return port > 0 && port <= 65535 ? port : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void initScenarios() {
        // Web：五种授权策略，全部指向演示站点 /demo-site 的真实 HTTP 端点，LIVE 也能认证成功。
        add(new Scenario("web-basic", "web", "Web · Basic 认证", "web-connector", "generic-http", "basic",
                site("basic"), 80, "demo", "mucp-demo",
                "fetchPage", "url", "抓取地址", site("basic"),
                "BasicStrategy 把 base64 凭证放进 Authorization；演示站点校验 demo/mucp-demo 后返回 200。",
                example("Basic 校验端点", site("basic")),
                example("httpbin 公共 Basic", "https://httpbin.org/basic-auth/user/passwd", "user", "passwd")));
        add(new Scenario("web-token", "web", "Web · Token 交换", "web-connector", "generic-http", "token-header",
                site("token"), 80, "demo", "mucp-demo",
                "fetchPage", "url", "抓取地址", site("profile"),
                "TokenExchangeStrategy POST 表单换 access_token，再以 Bearer 头抓取 profile。",
                example("Token 交换端点", site("token"))));
        add(new Scenario("web-form", "web", "Web · 表单 Cookie", "web-connector", "generic-http", "form-cookie",
                site("login"), 80, "demo", "mucp-demo",
                "fetchPage", "url", "抓取地址", site("profile"),
                "FormLoginStrategy POST 表单登录，响应 Set-Cookie 后由 WebSession 按目标域携带。",
                example("表单登录端点", site("login"))));
        add(new Scenario("web-apikey", "web", "Web · API Key", "web-connector", "generic-http", "api-key",
                site("api-key"), 80, "demo", "demo-api-key",
                "fetchPage", "url", "抓取地址", site("api-key"),
                "ApiKeyStrategy 无需登录请求，凭证直接作为 X-Api-Key 头携带。",
                example("API Key 校验端点", site("api-key"))));
        add(new Scenario("web-oauth2", "web", "Web · OAuth2 密码模式", "web-connector", "generic-http", "oauth2-demo",
                site("oauth2/token"), 80, "demo", "mucp-demo",
                "fetchPage", "url", "抓取地址", site("profile"),
                "oauth2-demo 是配置驱动的自定义策略：POST grant_type=password 换 token，沿用 Bearer 携带。",
                example("OAuth2 换 token 端点", site("oauth2/token"))));

        // 数据库：用应用自带的 H2 内存库做真实 JDBC 连接，sa / 空口令即可认证成功。
        add(new Scenario("database", "database", "Database 数据库", "database-connector", "h2", "password",
                "jdbc:h2:mem:mucp_demo;DB_CLOSE_DELAY=-1", 9092, "sa", "mucp-demo",
                "query", "sql", "SQL 查询", "SELECT 'mucp-ok' AS greeting",
                "使用示例应用自带的 H2 内存库；h2 型号由上层 application.yml 声明，不污染内置目录。",
                example("H2 内存库", "jdbc:h2:mem:mucp_demo;DB_CLOSE_DELAY=-1")));

        // SSH / Mail：rebex 公共测试机，用户名 demo / password。
        add(new Scenario("ssh", "ssh", "SSH 远程命令", "ssh-connector", "linux", "password",
                "test.rebex.net:22", 22, "demo", "password",
                "exec", "command", "Shell 命令", "echo mucp-ok",
                "test.rebex.net 是公开的 SSH 演示机，LIVE 模式可用 demo/password 真实登录执行命令。",
                example("REBEX 公共 SSH", "test.rebex.net:22"),
                example("REBEX SFTP 同端口", "test.rebex.net:22"),
                example("本机 SSH", "127.0.0.1:22")));
        add(new Scenario("mail", "mail", "Mail 邮箱", "mail-connector", "generic-imaps", "imap-password",
                "test.rebex.net:993", 993, "demo", "password",
                "listMessages", "folder", "邮件文件夹", "INBOX",
                "test.rebex.net 的 IMAPS 993 提供 demo/password 公共账号，可真实读取 Inbox。",
                example("REBEX 公共 IMAPS", "test.rebex.net:993"),
                example("REBEX IMAP 明文", "test.rebex.net:143"),
                example("163 邮箱（需授权码）", "imap.163.com:993")));
    }

    private void add(Scenario scenario) {
        scenarios.put(scenario.id, scenario);
    }

    /** 演示站点地址：按当前 server.port 生成，换端口也能跑。 */
    private String site(String path) {
        return "http://127.0.0.1:" + serverPort + "/demo-site/" + path;
    }

    private static Map<String, String> example(String label, String address) {
        return example(label, address, null, null);
    }

    private static Map<String, String> example(String label, String address,
                                               String username, String password) {
        Map<String, String> item = new LinkedHashMap<String, String>();
        item.put("label", label);
        item.put("address", address);
        if (username != null) { item.put("username", username); }
        if (password != null) { item.put("password", password); }
        return item;
    }

    /** 场景元数据：公共地址预设、演示账号与能力参数都由接口下发，页面不写死。 */
    public synchronized Map<String, Object> scenarios() {
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
        for (Scenario scenario : scenarios.values()) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", scenario.id);
            item.put("family", scenario.family);
            item.put("label", scenario.label);
            item.put("connector", scenario.connector);
            item.put("system", scenario.system);
            item.put("auth", scenario.auth);
            item.put("capability", scenario.capability);
            item.put("address", scenario.address);
            item.put("port", scenario.port);
            item.put("username", scenario.username);
            item.put("password", scenario.password);
            item.put("defaultPassword", scenario.defaultPassword);
            item.put("passwordEditable", true);
            item.put("paramName", scenario.paramName);
            item.put("paramLabel", scenario.paramLabel);
            item.put("paramDefault", scenario.paramDefault);
            item.put("hint", scenario.hint);
            item.put("examples", scenario.examples);
            items.add(item);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("mock", config.runtime().isMock());
        body.put("mode", config.runtime().isMock() ? "DEMO-MOCK" : "LIVE");
        body.put("scenarios", items);
        return body;
    }

    /** 改演示密码：只改页面预填值；建连用请求提交的凭证。空密码恢复内置默认值。 */
    public synchronized Map<String, Object> setPassword(String scenarioId, String password) {
        Scenario scenario = scenarios.get(scenarioId);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        if (scenario == null) {
            body.put("success", false);
            body.put("error", "未知场景: " + scenarioId);
            return body;
        }
        scenario.password = isBlank(password) ? scenario.defaultPassword : password;
        body.put("success", true);
        body.put("scenario", scenario.id);
        body.put("password", scenario.password);
        body.put("reset", isBlank(password));
        return body;
    }

    /**
     * 跑一次场景：提交的凭证直接建连授权 → 执行能力。
     * 失败也返回 200 + success=false，便于页面统一展示。
     */
    public synchronized Map<String, Object> run(String scenarioId, String address,
                                                String username, String password, String param) {
        long started = System.currentTimeMillis();
        Scenario scenario = scenarios.get(scenarioId);
        if (scenario == null) {
            return fail("未知场景: " + scenarioId, started);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("scenario", scenario.id);
        body.put("label", scenario.label);
        body.put("capability", scenario.capability);
        body.put("mode", config.runtime().isMock() ? "DEMO-MOCK" : "LIVE");

        if (isBlank(username) || isBlank(password)) {
            body.put("success", false);
            body.put("error", "请输入演示账号的用户名和密码");
            body.put("elapsedMs", elapsed(started));
            return body;
        }

        Target target;
        try {
            target = parse(address, scenario);
        } catch (IllegalArgumentException e) {
            body.put("success", false);
            body.put("error", e.getMessage());
            body.put("elapsedMs", elapsed(started));
            return body;
        }

        String old = sessionsByScenario.remove(scenario.id);
        if (old != null) {
            sessionBuilder.sessionManager().close(old);
        }

        String credentialId = "demo-" + UUID.randomUUID().toString().replace("-", "");
        String credentialRef = "vault://demo/" + credentialId;
        MucpConfig.CredentialConfig credential = new MucpConfig.CredentialConfig();
        credential.setType("PASSWORD");
        credential.setUsername(username.trim());
        credential.setSecret(password);
        config.credentialsForWrite().put(credentialId, credential);

        MucpSession session = null;
        try {
            String key = "demo-" + scenario.id + "-" + credentialId;
            MucpUrl.Builder url = MucpUrl.builder(target.host, target.port, target.path)
                    .hint(scenario.system)
                    .connector(scenario.connector)
                    .system(scenario.system)
                    .auth(scenario.auth)
                    .credential(credentialRef)
                    .homeUrl(target.homeUrl());
            // 演示站点的登录地址与抓取地址不同：登录走 homeUrl，能力走 url 参数。
            if ("web".equals(scenario.family)) {
                url.param("loginUrl", scenario.address);
            }
            if ("database".equals(scenario.family)) {
                url.param("jdbcUrl", scenario.address);
            }
            if ("mail".equals(scenario.family)) {
                url.param("mail.ssl.trust", "*");
            }
            session = sessionBuilder.build(EndpointSpec.of(key, url.create(), null));
            sessionsByScenario.put(scenario.id, session.getSessionId());

            Map<String, String> params = new LinkedHashMap<String, String>();
            params.put(scenario.paramName, isBlank(param) ? scenario.paramDefault : param.trim());
            if ("mail".equals(scenario.id)) {
                params.put("limit", "5");
            }
            CapabilityInvocation invocation = session.invoke(scenario.capability, params);

            body.put("success", invocation.isSuccess());
            body.put("data", invocation.getData());
            body.put("error", invocation.getError());
            body.put("connector", session.getConnector());
            body.put("system", session.getSystemType());
            body.put("auth", session.getAuthScheme());
            body.put("tokenRef", session.getAuthTokenRef());
            body.put("sessionId", session.getSessionId());
            body.put("credentialRef", credentialRef);
            body.put("note", config.runtime().isMock()
                    ? "已使用提交的凭证；授权态由 MockAuthStrategy 生成，未发起真实登录。"
                    : "已使用提交的凭证；授权由域策略真实执行。");
            return body;
        } catch (Exception e) {
            if (session != null) {
                sessionBuilder.sessionManager().close(session.getSessionId());
                sessionsByScenario.remove(scenario.id);
            }
            body.put("success", false);
            body.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            body.put("elapsedMs", elapsed(started));
            return body;
        } finally {
            // 明文密码只在凭证库里活到建连结束；续期所需凭证已由 SecurityContext 持有
            config.credentialsForWrite().remove(credentialId);
            if (!body.containsKey("elapsedMs")) {
                body.put("elapsedMs", elapsed(started));
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        for (String sessionId : sessionsByScenario.values()) {
            sessionBuilder.sessionManager().close(sessionId);
        }
        sessionsByScenario.clear();
    }

    /** 关闭场景当前会话，供页面「清理会话」使用。 */
    public Map<String, Object> close(String scenarioId) {
        String sessionId = sessionsByScenario.remove(scenarioId);
        if (sessionId != null) {
            sessionBuilder.sessionManager().close(sessionId);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("closed", sessionId != null);
        return body;
    }

    private Map<String, Object> fail(String message, long started) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("success", false);
        body.put("error", message);
        body.put("elapsedMs", elapsed(started));
        return body;
    }

    private static long elapsed(long started) {
        return System.currentTimeMillis() - started;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /** 地址只拆 host/port/path，不做任何目录推断——那是解析器的职责。 */
    private static Target parse(String address, Scenario scenario) {
        String value = address == null || address.trim().isEmpty() ? scenario.address : address.trim();
        String lower = value.toLowerCase();
        if (lower.startsWith("jdbc:h2:")) {
            // H2 内存库不是网络地址，连接串由 jdbcUrl 参数原样交给 JDBC 驱动。
            return new Target("127.0.0.1", scenario.port, null, null);
        }
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("jdbc:")) {
            MucpUrl parsed = MucpUrl.parse(value);
            String scheme = lower.startsWith("http://") ? "http"
                    : (lower.startsWith("https://") ? "https" : null);
            int port = parsed.getPort() == null
                    ? ("http".equals(scheme) ? 80 : ("https".equals(scheme) ? 443 : scenario.port))
                    : parsed.getPort();
            return new Target(parsed.getHost(), port, parsed.getPath(), scheme);
        }
        Matcher matcher = HOST_PORT.matcher(value);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("地址格式不对，应为 host:port 或完整 URL: " + value);
        }
        String host = matcher.group(1);
        int port = scenario.port;
        if (matcher.group(2) != null) {
            try {
                port = Integer.parseInt(matcher.group(2));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("端口非法: " + matcher.group(2));
            }
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("端口越界: " + port);
        }
        String path = matcher.group(3);
        String scheme = "web".equals(scenario.id) ? "https" : null;
        return new Target(host, port, path, scheme);
    }

    /** 地址解析结果：只含连接需要的三个字段 + Web 首页协议。 */
    private static final class Target {
        private final String host;
        private final int port;
        private final String path;
        private final String scheme;

        private Target(String host, int port, String path, String scheme) {
            this.host = host;
            this.port = port;
            this.path = path;
            this.scheme = scheme;
        }

        private String homeUrl() {
            if (scheme == null) {
                return null;
            }
            boolean standard = ("http".equals(scheme) && port == 80)
                    || ("https".equals(scheme) && port == 443);
            String base = scheme + "://" + host + (standard ? "" : ":" + port);
            return path == null || path.isEmpty() ? base : base + "/" + path;
        }
    }

    /** 一个场景的静态定义；演示账号与公共地址都在这里，页面从接口读取。 */
    private static final class Scenario {
    private final String id;
    private final String family;
    private final String label;
    private final String connector;
        private final String system;
        private final String auth;
        private final String address;
        private final int port;
        private final String username;
        private String password;
        private final String defaultPassword;
        private final String capability;
        private final String paramName;
        private final String paramLabel;
        private final String paramDefault;
        private final String hint;
        private final List<Map<String, String>> examples;

        private Scenario(String id, String family, String label, String connector, String system, String auth,
                         String address, int port, String username, String password,
                         String capability, String paramName, String paramLabel, String paramDefault,
                         String hint, Map<String, String>... examples) {
            this.id = id;
            this.family = family;
            this.label = label;
            this.connector = connector;
            this.system = system;
            this.auth = auth;
            this.address = address;
            this.port = port;
            this.username = username;
            this.password = password;
            this.defaultPassword = password;
            this.capability = capability;
            this.paramName = paramName;
            this.paramLabel = paramLabel;
            this.paramDefault = paramDefault;
            this.hint = hint;
            this.examples = Collections.unmodifiableList(new ArrayList<Map<String, String>>(
                    Arrays.asList(examples)));
        }
    }
}
