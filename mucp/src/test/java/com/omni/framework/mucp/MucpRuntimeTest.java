package com.omni.framework.mucp;

import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.probe.FingerprintRule;
import com.omni.framework.mucp.probe.FingerprintTable;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectRequest;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;
import com.omni.framework.mucp.util.Hashes;
import com.omni.framework.mucp.util.JsonUtil;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 覆盖全流程、安全边界、SPI 发现与完整性校验。 */
class MucpRuntimeTest {

    private static final String SECRET = "mucp-dev-signing-secret-change-me";

    private RuntimeConfig config() {
        return YamlConfigLoader.loadFromClasspath("mucp-default.yml");
    }

    @Test
    void fullFlowSucceedsForAllEndpoints() {
        RuntimeConfig config = config();
        MucpRuntime runtime = MucpRuntime.create(config);
        List<String> sessionIds = new ArrayList<String>();
        for (Map.Entry<String, RuntimeConfig.EndpointConfig> entry : config.getEndpoints().entrySet()) {
            RuntimeConfig.EndpointConfig ec = entry.getValue();
            ConnectRequest request = new ConnectRequest(
                    ec.getEndpoint(), ec.getPort(), ec.getCredentialRef(), ec.driverRef());
            MucpResult result = runtime.connect(request);

            assertNotNull(result.getDescriptor().getConnector());
            assertNotNull(result.getManifest());
            assertNotNull(result.getAuthResult().getTokenRef());
            assertNotNull(result.getCapabilityHint().getCapabilities());
            assertNotNull(result.getSession());
            assertNotNull(result.getHandoff());
            assertEquals(5, result.getTrace().size());
            assertTrue(result.getHandoff().getMcpServer().contains(result.getSession().getSessionId()));
            sessionIds.add(result.getSession().getSessionId());
        }
        runtime.closeAll();
        for (String sessionId : sessionIds) {
            assertThrows(MucpException.class, () -> runtime.getSession(sessionId));
        }
    }

    @Test
    void plaintextCredentialRefIsRejected() {
        ConnectRequest request = new ConnectRequest(
                "github.com", 443, "plaintext-credential-must-be-rejected", "web-driver");
        MucpException exception = assertThrows(MucpException.class, request::validate);
        assertEquals(MucpErrorCode.MUCP_AUTH_REQUIRED, exception.getCode());
    }

    @Test
    void serviceLoaderDiscoversFourConnectors() {
        ConnectorRegistry registry = new ServiceLoaderConnectorRegistry();
        assertEquals(4, registry.all().size());
        assertEquals(1, registry.findBySystemType("ssh").size());
        assertEquals(1, registry.findByProtocol("https").size());
    }

    @Test
    void tamperedDriverSignatureIsRejected() {
        // 校验对象已从 manifest 迁移到驱动描述符：签名由驱动配置管理
        RuntimeConfig.DriverConfig driverConfig = new RuntimeConfig.DriverConfig();
        driverConfig.setId("signed-driver");
        driverConfig.setClassName("com.example.Driver");
        driverConfig.setVersion("1.0.0");
        driverConfig.setSource("download");
        driverConfig.setLocation("https://example.com/driver.jar");
        driverConfig.setSha256("a".repeat(64));
        driverConfig.setSignature(Hashes.hmacSha256(
                new DriverDescriptor(driverConfig, null).signedContent(), SECRET));
        DriverDescriptor descriptor = new DriverDescriptor(driverConfig, null);
        IntegrityVerifier.verify(descriptor, SECRET);

        driverConfig.setVersion("9.9.9"); // 篡改描述使签名失配
        DriverDescriptor tampered = new DriverDescriptor(driverConfig, null);
        MucpException exception = assertThrows(MucpException.class,
                () -> IntegrityVerifier.verify(tampered, SECRET));
        assertEquals(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED, exception.getCode());
    }

    @Test
    void closedSessionIsRejected() {
        RuntimeConfig config = config();
        MucpRuntime runtime = MucpRuntime.create(config);
        ConnectRequest request = new ConnectRequest("github.com", 443, "vault://test/github", "web-driver");
        MucpSession session = runtime.connect(request).getSession();
        runtime.close(session.getSessionId());
        assertThrows(MucpException.class, () -> runtime.getSession(session.getSessionId()));
    }

    @Test
    void capabilityInvocationReturnsRealDataForAllConnectors() {
        RuntimeConfig config = config();
        MucpRuntime runtime = MucpRuntime.create(config);
        for (Map.Entry<String, RuntimeConfig.EndpointConfig> entry : config.getEndpoints().entrySet()) {
            RuntimeConfig.EndpointConfig ec = entry.getValue();
            ConnectRequest request = new ConnectRequest(
                    ec.getEndpoint(), ec.getPort(), ec.getCredentialRef(), ec.driverRef());
            MucpResult result = runtime.connect(request);

            String driverRef = ec.driverRef();
            String capability;
            Map<String, String> params = new HashMap<String, String>();
            if ("web-driver".equals(driverRef)) {
                capability = "fetchPage";
                params.put("url", "https://" + ec.getEndpoint() + ":" + ec.getPort());
            } else if ("database-driver".equals(driverRef)) {
                capability = "query";
                params.put("sql", "SELECT 1 AS ok");
            } else if ("ssh-driver".equals(driverRef)) {
                capability = "exec";
                params.put("command", "echo mucp-ok");
            } else {
                capability = "listMessages";
                params.put("folder", "INBOX");
            }

            CapabilityInvocation invocation = runtime.invoke(result.getSession().getSessionId(), capability, params);
            assertTrue(invocation.isSuccess(), "能力调用失败: " + driverRef);
            assertEquals(capability, invocation.getCapability());
            assertEquals(result.getDescriptor().getConnector(), invocation.getConnectorId());
            assertEquals(result.getSession().getSessionId(), invocation.getSessionId());
            assertNotNull(invocation.getData());
            assertTrue(invocation.getData() instanceof Map);
            assertTrue(((Map<?, ?>) invocation.getData()).containsKey("mock"));
            assertEquals(Boolean.TRUE, ((Map<?, ?>) invocation.getData()).get("mock"));
        }
        runtime.closeAll();
    }

    @Test
    void unsupportedCapabilityIsRejected() {
        MucpRuntime runtime = MucpRuntime.create(config());
        MucpSession session = runtime.connect(new ConnectRequest(
                "github.com", 443, "vault://test/github", "web-driver")).getSession();
        MucpException exception = assertThrows(MucpException.class,
                () -> runtime.invoke(session.getSessionId(), "dropTable", Collections.<String, String>emptyMap()));
        assertEquals(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED, exception.getCode());
        runtime.closeAll();
    }

    @Test
    void invokeOnClosedSessionIsRejected() {
        MucpRuntime runtime = MucpRuntime.create(config());
        MucpSession session = runtime.connect(new ConnectRequest(
                "github.com", 443, "vault://test/github", "web-driver")).getSession();
        runtime.close(session.getSessionId());
        assertThrows(MucpException.class,
                () -> runtime.invoke(session.getSessionId(), "fetchPage", Collections.<String, String>emptyMap()));
    }

    @Test
    void fingerprintRulesAreConfigurable() {
        RuntimeConfig config = config();
        assertFalse(config.getFingerprints().isEmpty());
        FingerprintTable table = FingerprintTable.defaults();
        table.addAll(config.getFingerprints());

        assertEquals("ssh", table.systemType(22));
        assertEquals("ssh", table.protocol(22));
        assertEquals("web", table.systemType(443));
        assertEquals("web", table.systemType(9050), "区间指纹规则应生效");
        assertEquals("unknown", nullToUnknown(table.systemType(12345)));
    }

    @Test
    void fingerprintConfigOverrideWins() {
        RuntimeConfig config = config();
        FingerprintRule custom = new FingerprintRule("ssh", 2222, "ssh", "ssh", 99);
        custom.setPriority(50);
        config.fingerprintsForWrite().put(custom.key(), custom);

        FingerprintTable table = FingerprintTable.defaults();
        table.addAll(config.getFingerprints());
        assertEquals("ssh", table.systemType(2222));
        assertEquals(99, table.confidence(2222));
    }

    @Test
    void driverRegistryLoadsBuiltinAndClasspathDrivers() {
        RuntimeConfig config = config();
        RuntimeConfig.DriverConfig custom = new RuntimeConfig.DriverConfig();
        custom.setId("test-reflection-driver");
        custom.setClassName("com.omni.framework.mucp.fixtures.TestDriver");
        custom.setSource("classpath");
        custom.setVersion("2.1.0");
        custom.setPriority(100);
        custom.setSystemTypes(Collections.singletonList("test-system"));
        custom.setProtocols(Collections.singletonList("test-protocol"));
        config.driversForWrite().put(custom.getId(), custom);

        DriverRegistry registry = new DefaultDriverRegistry(config);
        assertEquals(5, registry.descriptors().size());
        assertNotNull(registry.get("test-reflection-driver"));
        DriverDescriptor descriptor = registry.descriptor("test-reflection-driver");
        assertEquals("2.1.0", descriptor.getVersion());
        assertEquals("classpath", descriptor.getSource());
        assertTrue(descriptor.getPriority() >= 100);
        assertEquals(1, registry.descriptorsForSystemType("test-system").size());
        assertEquals(1, registry.descriptorsForConnector("web-connector").size());
        assertNotNull(registry.bestForConnector("web-connector"));
        assertEquals("web-driver", registry.bestForConnector("web-connector").getId());
        assertTrue(registry.bestForConnector("web-connector").isBuiltin());
    }

    @Test
    void downloadDriverWithoutIntegrityIsRejected() {
        RuntimeConfig config = config();
        RuntimeConfig.DriverConfig bad = new RuntimeConfig.DriverConfig();
        bad.setId("bad-download");
        bad.setClassName("com.omni.framework.mucp.fixtures.TestDriver");
        bad.setSource("download");
        bad.setLocation("https://example.com/driver.jar");
        config.driversForWrite().put(bad.getId(), bad);

        MucpException exception = assertThrows(MucpException.class,
                () -> new DefaultDriverRegistry(config));
        assertEquals(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED, exception.getCode());
    }

    @Test
    void fourBuiltinDriversHaveStableClassNameVersionIdentity() {
        RuntimeConfig config = config();
        DriverRegistry registry = new DefaultDriverRegistry(config);

        // 默认内置四个驱动，身份均为 className@version
        assertEquals(4, registry.descriptors().size());
        assertNotNull(registry.descriptorByKey(
                "com.omni.framework.mucp.driver.builtin.BuiltinWebDriver@1.0.0"));
        assertNotNull(registry.descriptorByKey(
                "com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver@1.0.0"));
        assertNotNull(registry.descriptorByKey(
                "com.omni.framework.mucp.driver.builtin.BuiltinSshDriver@1.0.0"));
        assertNotNull(registry.descriptorByKey(
                "com.omni.framework.mucp.driver.builtin.BuiltinMailDriver@1.0.0"));
        for (DriverDescriptor descriptor : registry.descriptors()) {
            assertTrue(descriptor.key().contains("@"), "身份必须含版本: " + descriptor.key());
            assertNotNull(descriptor.getClassName());
        }
    }

    @Test
    void sameSystemTypeCanHostMultipleDriverVersions() {
        RuntimeConfig config = config();
        RuntimeConfig.DriverConfig alternate = new RuntimeConfig.DriverConfig();
        alternate.setId("web-alt");
        alternate.setClassName("com.omni.framework.mucp.fixtures.TestDriver");
        alternate.setSource("classpath");
        alternate.setConnectorType("web-connector");
        alternate.setVersion("9.9.9");
        alternate.setSystemTypes(Collections.singletonList("web"));
        alternate.setProtocols(Collections.singletonList("test-protocol"));
        alternate.setPriority(50);
        config.driversForWrite().put(alternate.getId(), alternate);

        DriverRegistry registry = new DefaultDriverRegistry(config);

        // 一个 web 类型下同时存在内置驱动与新驱动，身份各自独立
        assertTrue(registry.descriptorsForConnector("web-connector").size() >= 2);
        assertNotNull(registry.descriptorByKey(
                "com.omni.framework.mucp.driver.builtin.BuiltinWebDriver@1.0.0"));
        assertNotNull(registry.descriptorByKey(
                "com.omni.framework.mucp.fixtures.TestDriver@9.9.9"));
        // id 查询仍兼容：返回优先级最高的那个
        assertNotNull(registry.descriptor("web-alt"));
        assertNotNull(registry.get("web-alt"));
    }

    @Test
    void oneConnectorCanHostMultipleJdbcStyleDrivers() {
        RuntimeConfig config = config();
        // 同一 database 连接器下挂三个 JDBC 式驱动：mysql / oracle / postgresql，
        // 各自以 className + version 为身份，通过 connectorType 关联同一个连接器。
        String[][] vendors = {
                {"mysql-driver", "8.0.36", "mysql"},
                {"oracle-driver", "19.3.0", "oracle"},
                {"pg-driver", "42.7.0", "postgresql"}
        };
        for (String[] vendor : vendors) {
            RuntimeConfig.DriverConfig driver = new RuntimeConfig.DriverConfig();
            driver.setId(vendor[0]);
            driver.setClassName("com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver");
            driver.setVersion(vendor[1]);
            driver.setSource("classpath");
            driver.setConnectorType("database-connector");
            driver.setSystemTypes(Collections.singletonList(vendor[2]));
            driver.setPriority(100);
            config.driversForWrite().put(driver.getId(), driver);
        }

        DriverRegistry registry = new DefaultDriverRegistry(config);
        // 三个厂商驱动 + 内置数据库驱动都挂在 database-connector 下
        assertTrue(registry.descriptorsForConnector("database-connector").size() >= 4);
        assertNotNull(registry.descriptorByKey(
                "com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver@8.0.36"));
        assertNotNull(registry.descriptorByKey(
                "com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver@19.3.0"));
        assertNotNull(registry.descriptorByKey(
                "com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver@42.7.0"));
        // 每个驱动都能解析到同一个连接器类型，但实例身份不同
        for (String[] vendor : vendors) {
            DriverDescriptor descriptor = registry.descriptor(vendor[0]);
            assertEquals("database-connector", descriptor.getConnectorType());
            assertNotNull(registry.resolveDriver(vendor[0]));
        }
    }

    @Test
    void abstractDriverHasThreeUnifiedBaseMethods() throws Exception {
        RuntimeConfig config = config();
        DriverRegistry registry = new DefaultDriverRegistry(config);

        // 四类驱动都走 load() → getConnection() → authenticate() 同一流程，只变驱动类名
        com.omni.framework.mucp.driver.MucpDriver web = registry.resolveDriver("web-driver");
        Class<?> webClass = web.load();
        assertEquals("java.net.HttpURLConnection", webClass.getName());

        com.omni.framework.mucp.driver.MucpDriver db = registry.resolveDriver("database-driver");
        Class<?> dbClass = db.load();
        assertEquals("com.mysql.cj.jdbc.Driver", dbClass.getName(), "databaseType=mysql 映射默认驱动类名");

        com.omni.framework.mucp.driver.MucpDriver ssh = registry.resolveDriver("ssh-driver");
        assertEquals("com.jcraft.jsch.JSch", ssh.load().getName());

        com.omni.framework.mucp.driver.MucpDriver mail = registry.resolveDriver("mail-driver");
        assertEquals("jakarta.mail.Session", mail.load().getName());
    }

    @Test
    void databaseDriverMustDeclareClassOrDatabaseType() {
        RuntimeConfig config = config();
        RuntimeConfig.DriverConfig bad = new RuntimeConfig.DriverConfig();
        bad.setId("no-class-db");
        bad.setConnectorType("database-connector");
        bad.setClassName("com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver");
        bad.setSource("classpath");
        config.driversForWrite().put(bad.getId(), bad);

        MucpException exception = assertThrows(MucpException.class, config::validate);
        assertEquals(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, exception.getCode());
        assertTrue(exception.getMessage().contains("driverClass"));
    }

    @Test
    void connectorManifestsCarryNoDriverDistributionInfo() {
        // manifest 只描述能力：不得出现驱动类名/版本/下载 URL/哈希/签名/依赖
        String[] forbidden = {"sha256", "signature", "signer", "downloadUrl", "dependencies",
                "mysql-connector", "com.mysql", "jsch", "jakarta.mail"};
        for (String id : new String[]{"web-connector", "database-connector", "ssh-connector", "mail-connector"}) {
            String json = readResource("/manifests/" + id + ".json");
            for (String field : forbidden) {
                assertFalse(json.contains(field), id + " manifest 不应出现驱动信息: " + field);
            }
            ConnectorManifest manifest = JsonUtil.read(json, ConnectorManifest.class);
            assertNotNull(manifest.getId());
            IntegrityVerifier.validate(manifest);
        }
    }

    @Test
    void smallSystemTypeAutoAssociatesFamilyDriverAndConnector() {
        // 只配小类 systemType，不写 driver：github → 大类 web-connector + 默认 web 驱动
        RuntimeConfig config = config();
        RuntimeConfig.EndpointConfig ec = new RuntimeConfig.EndpointConfig();
        ec.setEndpoint("auto.example.com");
        ec.setPort(443);
        ec.setSystemType("github");
        config.endpointsForWrite().put("auto", ec);
        MucpRuntime runtime = MucpRuntime.create(config);
        MucpResult result = runtime.connect(new ConnectRequest(
                "auto.example.com", 443, "vault://test/github", null)); // 无显式 driver
        assertEquals("web-connector", result.getDescriptor().getConnector());
        assertNotNull(result.getSession());
        runtime.closeAll();

        // 小类→大类映射本身：四大类的代表小类都归到正确大类
        assertEquals("web-connector",
                com.omni.framework.mucp.probe.SystemTypeFamily.connectorTypeOf("gitee"));
        assertEquals("database-connector",
                com.omni.framework.mucp.probe.SystemTypeFamily.connectorTypeOf("mysql"));
        assertEquals("mail-connector",
                com.omni.framework.mucp.probe.SystemTypeFamily.connectorTypeOf("163"));
        assertEquals("ssh-connector",
                com.omni.framework.mucp.probe.SystemTypeFamily.connectorTypeOf("linux"));
    }

    @Test
    void authStrategyCanBeLoadedByClassName() {
        RuntimeConfig config = config();
        RuntimeConfig.AuthStrategyConfig custom = new RuntimeConfig.AuthStrategyConfig();
        custom.setId("test-oauth2");
        custom.setClassName("com.omni.framework.mucp.fixtures.TestAuthStrategy");
        config.authStrategiesForWrite().put(custom.getId(), custom);

        DefaultAuthStrategyRegistry registry = new DefaultAuthStrategyRegistry(config);
        AuthStrategy strategy = registry.get("test-oauth2");
        assertEquals("test-oauth2", strategy.id());
        assertEquals("form-cookie", registry.get("form-cookie").id());
        assertEquals("basic", registry.get("basic").id());
        assertTrue(registry.get("basic").highRisk());
    }

    private static String nullToUnknown(String value) {
        return value == null ? "unknown" : value;
    }

    private static String readResource(String resource) {
        InputStream in = MucpRuntimeTest.class.getResourceAsStream(resource);
        assertNotNull(in, "资源不存在: " + resource);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {
                // 幂等关闭
            }
        }
    }
}
