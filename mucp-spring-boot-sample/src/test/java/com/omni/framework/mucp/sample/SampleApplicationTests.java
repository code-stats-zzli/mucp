package com.omni.framework.mucp.sample;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 端到端验证：四种来源、配置覆盖、REST connect + invoke。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
class SampleApplicationTests {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private RuntimeConfig config;

    @SuppressWarnings("unchecked")
    @Test
    void fourDriverSourcesAreRegistered() {
        Map<String, Object> body = rest.getForObject("/mucp/drivers", Map.class);
        List<Map<String, Object>> drivers = (List<Map<String, Object>>) body.get("drivers");
        Set<String> sources = new HashSet<String>();
        for (Map<String, Object> driver : drivers) {
            sources.add(String.valueOf(driver.get("source")));
        }
        assertTrue(sources.contains("builtin"), "内置兜底驱动应存在: " + sources);
        assertTrue(sources.contains("classpath"), "反射驱动应存在: " + sources);
        assertTrue(sources.contains("download"), "下载驱动应存在: " + sources);
        assertTrue(sources.contains("database"), "数据库驱动应存在: " + sources);
        assertTrue(sources.contains("spring-bean"), "Spring Bean 驱动应存在: " + sources);

        assertTrue(driverPresent(drivers, "sample-web-driver", "classpath"));
        assertTrue(driverPresent(drivers, "web-connector", "download"), "下载来源驱动应注册");
        assertTrue(driverPresent(drivers, "db-web-driver", "database"), "数据库表驱动行应被反射加载");

        // 驱动身份是 className@version：同 id 下内置与下载两个身份应共存，
        // 而 byId 查询返回优先级最高的 download 版本。
        long webIdentities = drivers.stream()
                .filter(d -> "web-connector".equals(d.get("id")))
                .count();
        assertTrue(webIdentities >= 2, "同 id 应可挂多个 className@version 身份，实际=" + webIdentities);
        assertTrue(drivers.stream().anyMatch(d ->
                "web-connector".equals(d.get("id"))
                        && String.valueOf(d.get("key")).endsWith("@1.0.0")), "内置身份应保留");
        assertTrue(drivers.stream().anyMatch(d ->
                "web-connector".equals(d.get("id"))
                        && String.valueOf(d.get("key")).endsWith("@2.0.0")), "下载身份应注册");
    }

    @SuppressWarnings("unchecked")
    private boolean driverPresent(List<Map<String, Object>> drivers, String id, String source) {
        for (Map<String, Object> driver : drivers) {
            if (id.equals(driver.get("id")) && source.equals(driver.get("source"))) {
                return true;
            }
        }
        return false;
    }

    /** 四类语义能力接口：业务方法层把通用 invoke 封装后可直接调用。 */
    @SuppressWarnings("unchecked")
    @Test
    void semanticCapabilityEndpointsCoverFourProtocols() {
        // Web：fetchPage
        Map<String, Object> web = rest.getForObject(
                "/mucp/web/fetch?key=github&url=https%3A%2F%2Fgithub.com", Map.class);
        assertEquals(Boolean.TRUE, web.get("success"), "Web 能力调用应成功");
        Map<String, Object> webData = (Map<String, Object>) web.get("data");
        assertEquals(200, ((Number) webData.get("status")).intValue());
        assertNotNull(webData.get("bodyPreview"));

        // Database：query
        Map<String, Object> db = rest.getForObject(
                "/mucp/db/query?key=mysql_local&sql=SELECT+1+AS+ok", Map.class);
        assertEquals(Boolean.TRUE, db.get("success"), "Database 能力调用应成功");
        Map<String, Object> dbData = (Map<String, Object>) db.get("data");
        assertTrue(((Number) dbData.get("rowCount")).intValue() > 0, "查询应返回行数据");

        // SSH：exec
        Map<String, Object> ssh = rest.getForObject(
                "/mucp/ssh/exec?key=ssh_local&command=echo+mucp-ok", Map.class);
        assertEquals(Boolean.TRUE, ssh.get("success"), "SSH 能力调用应成功");
        Map<String, Object> sshData = (Map<String, Object>) ssh.get("data");
        assertEquals(0, ((Number) sshData.get("exitCode")).intValue());
        assertTrue(String.valueOf(sshData.get("stdout")).contains("mucp-ok"));

        // Mail：listMessages
        Map<String, Object> mail = rest.getForObject(
                "/mucp/mail/list?key=mail_163&folder=INBOX&limit=3", Map.class);
        assertEquals(Boolean.TRUE, mail.get("success"), "Mail 能力调用应成功");
        Map<String, Object> mailData = (Map<String, Object>) mail.get("data");
        assertEquals("INBOX", mailData.get("folder"));
        assertTrue(((Number) mailData.get("count")).intValue() > 0, "邮箱应返回邮件列表");
    }

    @Test
    void upperConfigOverridesBuiltinFingerprint() {
        Map<String, Object> https = rest.getForObject("/mucp/fingerprints?port=443", Map.class);
        assertEquals("web", https.get("systemType"));
        assertEquals(99, ((Number) https.get("confidence")).intValue(), "application.yml 应覆盖内置 https 规则");
        assertEquals(60, ((Number) https.get("priority")).intValue());

        Map<String, Object> demo = rest.getForObject("/mucp/fingerprints?port=8088", Map.class);
        assertEquals("web", demo.get("systemType"), "新增指纹规则应生效");
        assertEquals(95, ((Number) demo.get("confidence")).intValue());
    }

    @SuppressWarnings("unchecked")
    @Test
    void connectThenInvokeForEachDriverSource() {
        String[][] cases = {
                {"github", "sample-web-driver", "bean-token", "fetchPage"},
                {"gitee", "web-connector", "oauth2-demo", "fetchPage"},
                {"demo-db-web", "db-web-driver", "oauth2-demo", "query"},
                {"spring-bean-demo", "spring-bean-web-driver", "form-cookie", "fetchPage"}
        };
        for (String[] item : cases) {
            String key = item[0];
            Map<String, Object> connected = rest.postForObject("/mucp/connect?key=" + key, null, Map.class);
            assertNotNull(connected, key);
            assertEquals(item[1], connected.get("connector"), key);
            assertEquals(item[1], connected.get("manifestId"), key);
            assertEquals(item[2], connected.get("authScheme"), key + " 应绑定指定授权策略");
            assertEquals(5, ((Number) connected.get("traceSize")).intValue(), key);
            assertTrue(String.valueOf(connected.get("mcpServer")).contains(String.valueOf(connected.get("sessionId"))));

            String invokeUrl = "/mucp/invoke/" + key + "?capability=" + item[3];
            if ("query".equals(item[3])) {
                invokeUrl += "&sql=SELECT%201%20AS%20ok";
            }
            Map<String, Object> invoked = rest.postForObject(invokeUrl, null, Map.class);
            assertNotNull(invoked, key);
            assertEquals(Boolean.TRUE, invoked.get("success"), key + " 能力调用失败: " + invoked.get("error"));
            assertEquals(item[3], invoked.get("capability"));
            assertEquals(Boolean.TRUE, ((Map<String, Object>) invoked.get("data")).get("mock"));

            Map<String, Object> closed = rest.exchange(
                    "/mucp/session/" + key,
                    org.springframework.http.HttpMethod.DELETE,
                    null,
                    Map.class).getBody();
            assertEquals(Boolean.TRUE, closed.get("closed"));
        }
    }

    @Test
    void coreConfigIsOverlayedFromApplicationYml() {
        assertTrue(config.isMock());
        assertEquals("github.com", config.getEndpoints().get("github").getEndpoint());
        assertEquals("sample-web-driver", config.getEndpoints().get("github").getConnector());
        assertEquals("oauth2-demo", config.getAuthStrategies().get("oauth2-demo").getId());
        assertNotNull(config.getAuthStrategies().get("oauth2-demo").getClassName());
        assertTrue(config.getDrivers().containsKey("sample-web-driver"));
        assertTrue(config.getDrivers().containsKey("db-registry"));
    }

    @Test
    void tamperedDownloadDriverIsRejected() {
        RuntimeConfig config = YamlConfigLoader.loadFromClasspath("mucp-default.yml");
        RuntimeConfig.DriverConfig bad = new RuntimeConfig.DriverConfig();
        bad.setId("tampered-download");
        bad.setSource("download");
        bad.setClassName("com.omni.framework.mucp.connector.web.WebConnector");
        bad.setLocation("file:///tmp/driver.jar");
        bad.setSha256("0000000000000000000000000000000000000000000000000000000000000000");
        bad.setSignature("not-a-valid-signature");
        config.driversForWrite().put(bad.getId(), bad);

        MucpException exception = assertThrows(MucpException.class,
                () -> new DefaultDriverRegistry(config, new ServiceLoaderConnectorRegistry()));
        assertEquals("MUCP_CONNECTOR_INTEGRITY_FAILED", exception.getCode().name());
    }

    @Test
    void builtinMailAndSshDriversStillWork() {
        String[][] cases = {{"mail_163", "mail-connector"}, {"ssh_local", "ssh-connector"}};
        for (String[] item : cases) {
            Map<String, Object> connected = rest.postForObject("/mucp/connect?key=" + item[0], null, Map.class);
            assertEquals(item[1], connected.get("connector"), "内置驱动兜底失败: " + item[0]);
            assertNotNull(connected.get("sessionId"));
        }
    }
}
