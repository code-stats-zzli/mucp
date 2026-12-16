package com.omni.framework.mucp.sample;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.resolver.EndpointFacts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 端到端验证：上层覆盖、五种驱动来源、REST connect + invoke + 审计落库。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "mucp.runtime.mock=true")
@ActiveProfiles("h2")
class SampleApplicationTests {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private MucpConfig config;

    @Autowired
    private DriverRegistry driverRegistry;

    @Test
    void upperConfigOverridesCatalogFieldByField() {
        MucpCatalog catalog = config.getCatalog();
        // 覆盖：github 授权改成 basic（其余字段继承内置）
        assertEquals("basic", catalog.system("web-connector", "github").getAuth());
        assertEquals("github.com", catalog.system("web-connector", "github").getHost());
        // 新增型号：内网门户（端口被 customizer 改成 7001）
        assertEquals(Integer.valueOf(7001), catalog.system("web-connector", "internal-portal")
                .getPorts().get(0));
        // 覆盖：数据库增删版本段后仍是两段
        assertEquals(2, catalog.system("database-connector", "mysql").getVersions().size());
        // 新增型号：达梦
        assertNotNull(catalog.system("database-connector", "dameng-prod"));
        // 四大类都有自定义型号
        assertNotNull(catalog.system("ssh-connector", "bastion"));
        assertNotNull(catalog.system("mail-connector", "mail-corp"));
        // 内置型号没有被上层冲掉
        assertNotNull(catalog.system("web-connector", "gitlab"));
        assertNotNull(catalog.system("mail-connector", "mail-qq"));
    }

    @Test
    void driverSourcesAreRegisteredWithStableIdentity() {
        Set<String> sources = new HashSet<String>();
        for (com.omni.framework.mucp.driver.DriverDescriptor descriptor : driverRegistry.descriptors()) {
            sources.add(descriptor.getSource());
            assertNotNull(descriptor.getId());
            assertEquals(descriptor.getId(), descriptor.key(), "驱动身份不允许带版本");
            assertNotNull(descriptor.getConnectorId(), "驱动必须绑定连接器: " + descriptor.getId());
        }
        assertTrue(sources.contains("builtin"), "内置驱动应存在: " + sources);
        assertTrue(sources.contains("classpath"), "classpath 驱动应存在（配置 + 代码）: " + sources);
        assertTrue(sources.contains("spring-bean"), "Spring Bean 驱动应存在: " + sources);
        assertEquals("web-connector", driverRegistry.descriptor("spring-bean-web-driver").getConnectorId());
        assertEquals("database-connector", driverRegistry.descriptor("sample-db-driver").getConnectorId());
    }

    @Test
    void endpointsAreResolvedAtStartup() {
        Map<String, EndpointFacts> resolved = config.getFacts();
        assertTrue(resolved.size() >= 8, "端点应全部解析: " + resolved.keySet());

        EndpointFacts github = resolved.get("github");
        assertEquals("web-connector", github.getConnectorId());
        assertEquals("https://github.com", github.getHomeUrl());
        assertEquals("github.com", github.getHost());
        assertEquals("oauth2-demo", github.getAuth(), "端点级授权覆盖应生效");
        assertEquals("web-driver", github.getDriverId());
        assertEquals(com.omni.framework.mucp.sample.driver.SampleWebDriver.class.getName(),
                driverRegistry.descriptor("web-driver").getClassName(), "配置应换掉 web 驱动实现");

        EndpointFacts mysql = resolved.get("mysql_local");
        assertEquals("com.mysql.cj.jdbc.Driver", mysql.getDriverClassName(), "版本 8.0.36 命中 >=8.0 版本段");
        assertEquals(Integer.valueOf(3306), mysql.getPort());

        EndpointFacts oracle = resolved.get("oracle_erp");
        assertEquals("oracle.jdbc.OracleDriver", oracle.getDriverClassName());
        assertEquals("sample-db-driver", oracle.getDriverId());

        EndpointFacts pg = resolved.get("pg_report");
        assertEquals("postgresql", pg.getSystemKey(), "只给 URL 也要拆出方言");
        assertEquals("10.0.0.22", pg.getHost());
        assertEquals("org.postgresql.Driver", pg.getDriverClassName());

        EndpointFacts mail = resolved.get("mail_163");
        assertEquals("imap.163.com", mail.getHost());
        assertEquals("imap-password", mail.getAuth());
    }

    @Test
    void fingerprintRulesCanBeOverridden() {
        // 443 被多个 Web 型号共用 → 不进端口索引，由指纹规则给出大类
        Map<String, Object> https = rest.getForObject("/mucp/fingerprints?port=443", Map.class);
        assertEquals("rule", https.get("source"));
        @SuppressWarnings("unchecked")
        Map<String, Object> httpsRule = (Map<String, Object>) https.get("rule");
        assertEquals("web-connector", httpsRule.get("connector"));
        assertEquals(99, ((Number) httpsRule.get("confidence")).intValue(), "上层同名规则应覆盖内置");

        Map<String, Object> intranet = rest.getForObject("/mucp/fingerprints?port=8150", Map.class);
        assertEquals("rule", intranet.get("source"), "新增端口段规则应生效");
        @SuppressWarnings("unchecked")
        Map<String, Object> rule = (Map<String, Object>) intranet.get("rule");
        assertEquals("sample-intranet-web", rule.get("name"));

        Map<String, Object> redis = rest.getForObject("/mucp/fingerprints?port=6379", Map.class);
        assertEquals("示例：Redis 未建模，且此处覆盖了内置提示（上层同名端口覆盖）", redis.get("unsupported"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void connectAndInvokeForFourFamilies() {
        String[][] cases = {
                {"github", "web-connector", "fetchPage"},
                {"mysql_local", "database-connector", "query"},
                {"ssh_local", "ssh-connector", "exec"},
                {"mail_163", "mail-connector", "listMessages"}
        };
        for (String[] item : cases) {
            Map<String, Object> connected = rest.postForObject("/mucp/connect?key=" + item[0], null, Map.class);
            assertNotNull(connected, item[0]);
            assertEquals(item[1], connected.get("connector"), item[0]);
            assertNotNull(connected.get("sessionId"), item[0]);
            assertTrue(String.valueOf(connected.get("mcpServer"))
                    .contains(String.valueOf(connected.get("sessionId"))), item[0]);

            String url = "/mucp/invoke/" + item[0] + "?capability=" + item[2];
            if ("query".equals(item[2])) {
                url += "&sql=SELECT%201%20AS%20ok";
            } else if ("exec".equals(item[2])) {
                url += "&command=echo+mucp-ok";
            }
            Map<String, Object> invoked = rest.postForObject(url, null, Map.class);
            assertEquals(Boolean.TRUE, invoked.get("success"), item[0] + " 能力失败: " + invoked.get("error"));
            assertEquals(item[2], invoked.get("capability"));
            assertEquals(Boolean.TRUE, ((Map<String, Object>) invoked.get("data")).get("mock"));

            Map<String, Object> closed = rest.exchange("/mucp/session/" + item[0],
                    org.springframework.http.HttpMethod.DELETE, null, Map.class).getBody();
            assertEquals(Boolean.TRUE, closed.get("closed"));
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void semanticEndpointsWorkAndAuditIsWritten() {
        Map<String, Object> web = rest.getForObject(
                "/mucp/web/fetch?key=github&url=https%3A%2F%2Fgithub.com", Map.class);
        assertEquals(Boolean.TRUE, web.get("success"));

        Map<String, Object> db = rest.getForObject(
                "/mucp/db/query?key=mysql_local&sql=SELECT+1+AS+ok", Map.class);
        assertEquals(Boolean.TRUE, db.get("success"));

        Map<String, Object> audit = rest.getForObject("/mucp/audit", Map.class);
        assertTrue(((List<Map<String, Object>>) audit.get("rows")).size() >= 2,
                "每次 connect 都应写一条审计（证明数据源初始化顺序正确）");
    }

    @SuppressWarnings("unchecked")
    @Test
    void jdbcStyleEndpointsNeedNoKeyOrSessionId() {
        // 一行 build(url)：mucp 协议 URL + 凭证引用，底层探测 + 七阶段 + DriverManager
        Map<String, Object> connected = rest.postForObject(
                "/mucp/jdbc/connect?url=mucp:mysql://10.0.0.5:3306/demo"
                        + "&credential=vault://sample/mysql",
                null, Map.class);
        assertNotNull(connected);
        assertEquals("database-connector", connected.get("connector"));
        assertEquals("mysql", connected.get("systemType"));
        assertTrue(String.valueOf(connected.get("auth")).length() > 0);
        String sessionId = String.valueOf(connected.get("sessionId"));

        // invoke 只需 sessionId + capability，不再传连接器/密钥
        Map<String, Object> invoked = rest.postForObject(
                "/mucp/jdbc/invoke/" + sessionId + "?capability=query&sql=SELECT+1",
                null, Map.class);
        assertEquals(Boolean.TRUE, invoked.get("success"), "JDBC 式能力调用失败: " + invoked.get("error"));
        assertEquals("query", invoked.get("capability"));

        // 裸 host:port 也能建连（端口指纹补全）
        Map<String, Object> bare = rest.postForObject(
                "/mucp/jdbc/connect?url=10.0.0.6:22&credential=vault://sample/ssh",
                null, Map.class);
        assertEquals("ssh-connector", bare.get("connector"));
    }

    @Test
    void catalogAndDriversEndpointsAreDiagnosable() {
        Map<String, Object> catalog = rest.getForObject("/mucp/catalog", Map.class);
        assertEquals(4, ((List<?>) catalog.get("connectors")).size());

        Map<String, Object> endpoints = rest.getForObject("/mucp/endpoints", Map.class);
        assertEquals(Boolean.TRUE, endpoints.get("mock"));
        Map<String, Object> resolved = (Map<String, Object>) endpoints.get("endpoints");
        assertTrue(resolved.containsKey("github"));

        Map<String, Object> drivers = rest.getForObject("/mucp/drivers", Map.class);
        assertTrue(((List<?>) drivers.get("drivers")).size() >= 6);
    }

    @SuppressWarnings("unchecked")
    @Test
    void demoScenariosExposeFourFamiliesAndPublicAddresses() {
        Map<String, Object> body = rest.getForObject("/mucp/demo/scenarios", Map.class);
        assertEquals("DEMO-MOCK", body.get("mode"));
        List<Map<String, Object>> scenarios = (List<Map<String, Object>>) body.get("scenarios");
        assertEquals(8, scenarios.size());

        Set<String> ids = new HashSet<String>();
        Set<String> families = new HashSet<String>();
        for (Map<String, Object> scenario : scenarios) {
            ids.add(String.valueOf(scenario.get("id")));
            families.add(String.valueOf(scenario.get("family")));
            assertTrue(((List<?>) scenario.get("examples")).size() >= 1,
                    "每个场景都要有常见公共地址: " + scenario.get("id"));
            assertNotNull(scenario.get("username"));
            assertNotNull(scenario.get("password"));
        }
        assertTrue(families.containsAll(java.util.Arrays.asList("web", "database", "ssh", "mail")));
        assertTrue(ids.containsAll(java.util.Arrays.asList(
                "web-basic", "web-token", "web-form", "web-apikey", "web-oauth2",
                "database", "ssh", "mail")));
    }

    @SuppressWarnings("unchecked")
    @Test
    void demoRunAuthenticatesAndReturnsDataForFourFamilies() {
        String[][] cases = {
                {"web-basic", "demo", "demo-secret-web", "fetchPage"},
                {"web-token", "demo", "demo-secret-web", "fetchPage"},
                {"web-form", "demo", "demo-secret-web", "fetchPage"},
                {"web-apikey", "demo", "demo-secret-web", "fetchPage"},
                {"web-oauth2", "demo", "demo-secret-web", "fetchPage"},
                {"database", "sa", "demo-secret-db", "query"},
                {"ssh", "demo", "demo-secret-ssh", "exec"},
                {"mail", "demo", "demo-secret-mail", "listMessages"}
        };
        for (String[] item : cases) {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<String, String>();
            form.add("scenario", item[0]);
            form.add("username", item[1]);
            form.add("password", item[2]);

            Map<String, Object> result = rest.postForObject("/mucp/demo/run", form, Map.class);
            assertEquals(Boolean.TRUE, result.get("success"), item[0] + " 场景失败: " + result.get("error"));
            assertEquals(item[3], result.get("capability"), item[0]);
            assertNotNull(result.get("auth"), item[0]);
            assertNotNull(result.get("tokenRef"), item[0]);
            assertNotNull(result.get("sessionId"), item[0]);
            assertEquals(Boolean.TRUE, ((Map<String, Object>) result.get("data")).get("mock"), item[0]);
            assertFalse(String.valueOf(result).contains(item[2]), "密码不得出现在返回结果里: " + item[0]);
        }
    }

    @Test
    void demoRunRejectsMissingCredentialsWithoutBuildingSession() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<String, String>();
        form.add("scenario", "web-basic");
        form.add("username", "user");

        Map<String, Object> result = rest.postForObject("/mucp/demo/run", form, Map.class);
        assertEquals(Boolean.FALSE, result.get("success"));
        assertTrue(String.valueOf(result.get("error")).contains("用户名和密码"));
        assertFalse(result.containsKey("sessionId"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void demoPasswordCanBeChangedAndReset() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<String, String>();
        form.add("scenario", "web-basic");
        form.add("password", "my-own-secret");
        Map<String, Object> changed = rest.postForObject("/mucp/demo/password", form, Map.class);
        assertEquals(Boolean.TRUE, changed.get("success"));
        assertEquals("my-own-secret", changed.get("password"));

        Map<String, Object> scenarios = rest.getForObject("/mucp/demo/scenarios", Map.class);
        List<Map<String, Object>> items = (List<Map<String, Object>>) scenarios.get("scenarios");
        Map<String, Object> web = items.get(0);
        assertEquals("my-own-secret", web.get("password"));
        assertEquals(Boolean.TRUE, web.get("passwordEditable"));

        // 改过的密码直接参与建连，不再被内置值拦截
        MultiValueMap<String, String> run = new LinkedMultiValueMap<String, String>();
        run.add("scenario", "web-basic");
        run.add("username", "user");
        run.add("password", "my-own-secret");
        Map<String, Object> result = rest.postForObject("/mucp/demo/run", run, Map.class);
        assertEquals(Boolean.TRUE, result.get("success"), String.valueOf(result.get("error")));
        assertFalse(String.valueOf(result).contains("my-own-secret"), "密码不得出现在返回结果里");

        MultiValueMap<String, String> reset = new LinkedMultiValueMap<String, String>();
        reset.add("scenario", "web-basic");
        reset.add("password", "");
        Map<String, Object> restored = rest.postForObject("/mucp/demo/password", reset, Map.class);
        assertEquals("mucp-demo", restored.get("password"));
        assertEquals(Boolean.TRUE, restored.get("reset"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void probeTargetsCoverFourFamiliesWithPorts() {
        Map<String, Object> body = rest.getForObject("/mucp/probe/targets", Map.class);
        List<Map<String, Object>> targets = (List<Map<String, Object>>) body.get("targets");
        Set<String> categories = new HashSet<String>();
        Set<String> addresses = new HashSet<String>();
        for (Map<String, Object> target : targets) {
            categories.add(String.valueOf(target.get("category")));
            String address = String.valueOf(target.get("address"));
            addresses.add(address);
            assertFalse(address.contains("127.0.0.1"), "目标必须是公共地址: " + address);
            assertFalse(address.contains("localhost"), "目标必须是公共地址: " + address);
            assertTrue(((Number) target.get("port")).intValue() > 0);
            assertNotNull(target.get("credentialHint"), "每个目标都要说明凭证怎么来: " + address);
            assertNotNull(target.get("scenarioId"));
        }
        assertTrue(categories.containsAll(java.util.Arrays.asList("web", "database", "ssh", "mail")));
        assertTrue(addresses.contains("db4free.net:3306"), "数据库类要有公共可测目标");
        assertTrue(addresses.contains("test.rebex.net:22"), "SSH 类要有公共可测目标");
        assertTrue(addresses.contains("test.rebex.net:993"), "邮箱类要有公共可测目标");
        for (Map<String, Object> target : targets) {
            if ("test.rebex.net:22".equals(target.get("address"))) {
                assertEquals("demo", target.get("username"));
                assertEquals("password", target.get("password"));
            }
        }
        assertTrue(((List<?>) body.get("probeIds")).contains("tcp-fingerprint"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void probeExplainsKnownSystemAuthAndFingerprintBasis() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<String, String>();
        form.add("address", "db4free.net:3306");
        Map<String, Object> result = rest.postForObject("/mucp/probe", form, Map.class);
        assertEquals(Boolean.TRUE, result.get("success"), String.valueOf(result.get("error")));
        assertEquals(Boolean.TRUE, result.get("known"));
        assertEquals(Boolean.TRUE, result.get("canConnect"), "可达且已知才开放页面凭证输入");
        assertEquals("mysql", result.get("system"));
        assertEquals("database-connector", result.get("connector"));
        assertEquals("password", result.get("auth"));
        assertNotNull(result.get("authDescription"));
        assertTrue(((List<?>) result.get("capabilities")).contains("query"));

        Map<String, Object> fingerprint = (Map<String, Object>) result.get("fingerprint");
        assertEquals("mysql", ((Map<String, Object>) fingerprint.get("portRule")).get("name"));
        assertNotNull(fingerprint.get("raw"), "探测器原文必须返回给页面原样展示");
        assertEquals(fingerprint.get("raw"), result.get("rawFingerprint"));
        assertFalse(((List<?>) fingerprint.get("rawBanners")).isEmpty());
        List<String> basis = (List<String>) result.get("basis");
        assertTrue(basis.size() >= 8, "依据要覆盖端口、原文、目录、来源与阈值: " + basis);
        boolean authExplained = false;
        boolean thresholdExplained = false;
        for (String line : basis) {
            if (line.contains("auth=password")) { authExplained = true; }
            if (line.contains("置信度阈值")) { thresholdExplained = true; }
        }
        assertTrue(authExplained, "认证方式的目录依据应在 basis 中: " + basis);
        assertTrue(thresholdExplained, "置信度判定规则应在 basis 中: " + basis);
    }

    @Test
    void probeReportsUnknownAndUnreachableClearly() {
        MultiValueMap<String, String> unknown = new LinkedMultiValueMap<String, String>();
        unknown.add("address", "127.0.0.1:23456");
        Map<String, Object> unknownResult = rest.postForObject("/mucp/probe", unknown, Map.class);
        assertEquals(Boolean.FALSE, unknownResult.get("known"));
        assertEquals(Boolean.FALSE, unknownResult.get("canConnect"), "未知系统不能开放凭证输入");
        assertEquals("未知系统", unknownResult.get("system"));
        assertNotNull(unknownResult.get("basis"));

        Map<String, Object> redis = rest.getForObject("/mucp/fingerprints?port=6379", Map.class);
        assertNotNull(redis.get("unsupported"), "未建模服务仍由目录给出明确提示");
    }

    @SuppressWarnings("unchecked")
    @Test
    void genericProbeConnectAndInvokeAcrossFamilies() {
        String[][] cases = {
                {"127.0.0.1:3306", "query", "sql=SELECT 1 AS ok"},
                {"127.0.0.1:22", "exec", "command=echo+ok"},
                {"imap.163.com:993", "listMessages", "folder=INBOX&limit=5"},
                {"https://github.com", "fetchPage", "url=https://github.com"}
        };
        for (String[] item : cases) {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<String, String>();
            form.add("address", item[0]);
            form.add("username", "demo");
            form.add("password", "demo-secret");
            Map<String, Object> connected = rest.postForObject("/mucp/probe/connect", form, Map.class);
            assertEquals(Boolean.TRUE, connected.get("success"), item[0] + " " + connected.get("error"));
            String sessionId = String.valueOf(connected.get("sessionId"));
            assertTrue(((List<?>) connected.get("capabilities")).contains(item[1]));

            MultiValueMap<String, String> invocation = new LinkedMultiValueMap<String, String>();
            invocation.add("sessionId", sessionId);
            invocation.add("capability", item[1]);
            for (String pair : item[2].split("&")) {
                int eq = pair.indexOf('=');
                invocation.add(pair.substring(0, eq), pair.substring(eq + 1));
            }
            Map<String, Object> called = rest.postForObject("/mucp/probe/invoke", invocation, Map.class);
            assertEquals(Boolean.TRUE, called.get("success"), item[0] + " " + called.get("error"));
            assertEquals(item[1], called.get("capability"));

            MultiValueMap<String, String> close = new LinkedMultiValueMap<String, String>();
            close.add("sessionId", sessionId);
            assertEquals(Boolean.TRUE, rest.postForObject("/mucp/probe/close", close, Map.class).get("closed"));
        }
    }

    @Test
    void v2CasScenarioMetadataIsExposed() {
        Map<String, Object> meta = rest.getForObject("/mucp/v2/cas/scenario", Map.class);
        assertEquals("CAS 2.0 / service ticket", meta.get("protocol"));
        assertEquals("v2.0.0", meta.get("version"));
        assertEquals(Boolean.FALSE, meta.get("browserRequired"));
        assertEquals("demo", meta.get("username"));
        assertEquals(6, ((List<?>) meta.get("steps")).size(), "六步握手说明");
        assertEquals(4, ((List<?>) meta.get("extensionPoints")).size(), "四个扩展点");
    }

    @Test
    void v2CasLoginSucceedsWithDemoCredentials() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<String, String>();
        form.add("username", "demo");
        form.add("password", "mucp-demo");
        Map<String, Object> result = rest.postForObject("/mucp/v2/cas/run", form, Map.class);
        assertEquals(Boolean.TRUE, result.get("success"), String.valueOf(result.get("error")));
        assertEquals("demo", result.get("username"));
        Map<String, Object> data = (Map<String, Object>) result.get("data");
        assertNotNull(data);
        assertEquals("demo", data.get("user"));
        assertEquals("Demo User", data.get("displayName"));
        assertEquals("form-cookie", result.get("authScheme"));
        List<?> trace = (List<?>) result.get("trace");
        assertTrue(trace.size() >= 4, "应返回 prepare/challenge/verify/SecurityContext 轨迹");
    }

    @Test
    void v2CasLoginRejectsWrongPassword() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<String, String>();
        form.add("username", "demo");
        form.add("password", "wrong-password");
        Map<String, Object> result = rest.postForObject("/mucp/v2/cas/run", form, Map.class);
        assertEquals(Boolean.FALSE, result.get("success"));
        assertNotNull(result.get("error"));
    }
}
