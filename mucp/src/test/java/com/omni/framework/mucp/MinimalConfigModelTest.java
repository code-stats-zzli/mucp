package com.omni.framework.mucp;

import com.omni.framework.mucp.message.ConnectRequest;
import com.omni.framework.mucp.profile.BuiltinProfiles;
import com.omni.framework.mucp.resolver.ConfigMerger;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证"用户少输入"模型：内置档案补全、小类→大类关联、公共配置引用、大类驱动兜底。
 */
class MinimalConfigModelTest {

    private RuntimeConfig config() {
        return YamlConfigLoader.loadFromClasspath("mucp-default.yml");
    }

    @Test
    void builtinProfilesCoverAllFourFamilies() {
        // 常见系统在代码里内置：端口/协议/大类/小类驱动/认证，无需用户配置
        assertEquals("web", BuiltinProfiles.of("github").getFamily());
        assertEquals("web-connector", BuiltinProfiles.of("gitee").getConnectorType());
        assertEquals("database", BuiltinProfiles.of("mysql").getFamily());
        assertEquals("ssh", BuiltinProfiles.of("linux").getFamily());
        assertEquals("mail", BuiltinProfiles.of("163").getFamily());

        assertEquals(443, BuiltinProfiles.of("github").getPort());
        assertEquals("https", BuiltinProfiles.of("github").getProtocol());
        assertEquals("github.com", BuiltinProfiles.of("github").getDefaultHost());
        assertEquals("com.mysql.cj.jdbc.Driver", BuiltinProfiles.of("mysql").getDriverClass());
        assertEquals("com.jcraft.jsch.JSch", BuiltinProfiles.of("ssh").getDriverClass());
        assertEquals("jakarta.mail.Session", BuiltinProfiles.of("163").getDriverClass());
    }

    @Test
    void minimalEndpointsAreResolvedFromProfiles() {
        // mucp-default.yml 端点只写了"名字 + 凭证"，其余字段由推断链补全
        RuntimeConfig config = config();
        for (Map.Entry<String, RuntimeConfig.EndpointConfig> entry : config.getEndpoints().entrySet()) {
            RuntimeConfig.EndpointConfig ec = entry.getValue();
            assertNotNull(ec.getEndpoint(), entry.getKey() + " 端点地址应自动补全");
            assertNotNull(ec.getPort(), entry.getKey() + " 端口应自动补全");
            assertNotNull(ec.getSystemType(), entry.getKey() + " 小类应自动补全");
            assertNotNull(ec.driverRef(), entry.getKey() + " 大类驱动应自动补全");
            assertNotNull(ec.credentialRef(), entry.getKey() + " 凭证引用应自动补全");
        }
        // 代表值：github → web-driver(443)；mysql_local → database-driver(3306)
        RuntimeConfig.EndpointConfig github = config.getEndpoints().get("github");
        assertEquals("github", github.getSystemType());
        assertEquals("github.com", github.getEndpoint());
        assertEquals(Integer.valueOf(443), github.getPort());
        assertEquals("web-driver", github.getDriver());

        RuntimeConfig.EndpointConfig mysql = config.getEndpoints().get("mysql_local");
        assertEquals("mysql", mysql.getSystemType());
        assertEquals("127.0.0.1", mysql.getEndpoint());
        assertEquals(Integer.valueOf(3306), mysql.getPort());
        assertEquals("database-driver", mysql.getDriver());
    }

    @Test
    void familyDriverIdentityHasNoVersion() {
        BuiltinProfiles.Profile web = BuiltinProfiles.of("github");
        // 大类驱动靠 id/class 匹配，无版本；小类驱动才带 className@version
        assertEquals("web-driver", web.getFamilyDriverId());
        assertNotNull(web.getDriverClass());
        assertNotNull(web.getDriverVersion());
        assertTrue(web.getDriverVersion().matches("\\d+\\.\\d+\\.\\d+"), "小类驱动版本应为 x.y.z");
    }

    @Test
    void sharedDriverConfigCanOverrideEndpoint() {
        RuntimeConfig config = config();
        RuntimeConfig.DriverConfig shared = new RuntimeConfig.DriverConfig();
        shared.setId("shared-mysql-8");
        shared.setClassName("com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver");
        shared.setVersion("8.0.36");
        shared.setSource("classpath");
        shared.setConnectorType("database-connector");
        shared.setDatabaseType("mysql");
        shared.setPriority(100);
        config.driverConfigsForWrite().put(shared.getId(), shared);

        RuntimeConfig.EndpointConfig ec = new RuntimeConfig.EndpointConfig();
        ec.setEndpoint("10.0.0.5");
        ec.setPort(3306);
        ec.setSystemType("mysql");
        ec.setCredential("vault://test/mysql");
        ec.setDriverConfig("shared-mysql-8"); // 端点引用公共配置
        config.endpointsForWrite().put("orders-db", ec);

        ConfigMerger.merge(config);

        assertEquals("shared-mysql-8", ec.getDriver(), "端点应引用公共驱动配置");
        assertTrue(config.getDrivers().containsKey("shared-mysql-8"), "公共配置应注册进驱动注册表");
    }

    @Test
    void urlOnlyEndpointInfersSystemTypeAndConnector() {
        RuntimeConfig config = config();
        RuntimeConfig.EndpointConfig ec = new RuntimeConfig.EndpointConfig();
        ec.setUrl("jdbc:postgresql://10.0.0.6:5432/app"); // 只有 URL + 凭证
        ec.setCredential("vault://test/mysql");
        config.endpointsForWrite().put("pg-app", ec);

        ConfigMerger.merge(config);
        config.validate();

        assertEquals("postgresql", ec.getSystemType(), "URL 方言应推断出小类");
        assertEquals("10.0.0.6", ec.getEndpoint());
        assertEquals(Integer.valueOf(5432), ec.getPort());
        assertEquals("database-driver", ec.getDriver());
    }

    @Test
    void minimalConfigStillConnectsAllEndpoints() {
        RuntimeConfig config = config();
        MucpRuntime runtime = MucpRuntime.create(config);
        for (Map.Entry<String, RuntimeConfig.EndpointConfig> entry : config.getEndpoints().entrySet()) {
            RuntimeConfig.EndpointConfig ec = entry.getValue();
            ConnectRequest request = new ConnectRequest(
                    ec.getEndpoint(), ec.getPort(), ec.credentialRef(), ec.getDriver());
            MucpResult result = runtime.connect(request);
            assertNotNull(result.getSession(), entry.getKey() + " 应建立会话");
            assertNotNull(result.getManifest());
            assertNotNull(result.getAuthResult().getTokenRef());
        }
        runtime.closeAll();
    }
}
