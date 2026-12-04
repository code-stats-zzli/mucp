package com.omni.framework.mucp;

import com.omni.framework.mucp.auth.AuthCarrier;
import com.omni.framework.mucp.auth.AuthContext;
import com.omni.framework.mucp.auth.AuthMode;
import com.omni.framework.mucp.auth.AuthRequest;
import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.AuthStrategy;
import com.omni.framework.mucp.auth.AuthStrategyRegistry;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.auth.NoAuth;
import com.omni.framework.mucp.auth.support.FormLoginOptions;
import com.omni.framework.mucp.auth.support.FormLoginStrategy;
import com.omni.framework.mucp.builder.DefaultConnectionBuilder;
import com.omni.framework.mucp.builder.MucpSessionBuilder;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.CapabilityStatement;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.connector.support.AbstractConnector;
import com.omni.framework.mucp.connector.support.DefaultConnection;
import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.builtin.BuiltinWebDriver;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.fixtures.CountingDriver;
import com.omni.framework.mucp.fixtures.TestDriver;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.util.Hashes;
import com.omni.framework.mucp.util.JsonUtil;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 覆盖全流程、安全边界、SPI 发现、驱动注册与完整性校验（MucpSessionBuilder 一条线）。 */
class MucpCoreTest {

    private static final String SECRET = "mucp-dev-signing-secret-change-me";

    /** 内置目录 + 四类各一个端点；全是 mock，不联网。 */
    private MucpConfig config() {
        MucpConfig config = YamlConfigLoader.loadBase("classpath:" + YamlConfigLoader.BUILTIN_CATALOG);
        addEndpoint(config, "github", "web-connector", "github", null, null, "vault://test/github");
        addEndpoint(config, "mysql_demo", "database-connector", "mysql", null, "10.0.0.5", "vault://test/mysql");
        addEndpoint(config, "ssh_demo", "ssh-connector", "linux", null, "10.0.0.6", "vault://test/ssh");
        addEndpoint(config, "mail_demo", "mail-connector", "mail-163", null, null, "vault://test/mail");
        for (String key : new String[]{"github", "mysql", "ssh", "mail"}) {
            MucpConfig.CredentialConfig credential = new MucpConfig.CredentialConfig();
            credential.setType("PASSWORD");
            credential.setUsername("<YOUR_USER>");
            credential.setSecret("<YOUR_SECRET>");
            config.credentialsForWrite().put(key, credential);
        }
        return YamlConfigLoader.finish(config);
    }

    @Test
    void fullFlowSucceedsForFourFamilies() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        assertEquals(4, config.getFacts().size());

        for (Map.Entry<String, EndpointFacts> entry : config.getFacts().entrySet()) {
            EndpointFacts resolved = entry.getValue();
            MucpSession session = builder.build(resolved);
            assertNotNull(session.getSessionId());
            assertNotNull(session.connection(), "会话必须绑定活连接");
            assertEquals(resolved.getConnectorId(), session.getConnector());
            assertNotNull(session.getAuthScheme());
            assertNotNull(session.getAuthTokenRef());
            assertNotNull(session.getExpiresAt());
            MucpConnection connection = session.connection();
            assertTrue(connection.isOpen());
            assertTrue(connection.statement().capabilities().size() > 0);
            connection.close();
        }
        builder.sessionManager().closeAll();
        config.close();
    }

    @Test
    void driverIdentityIsIdAndHasNoVersion() {
        DriverRegistry registry = new DefaultDriverRegistry(config());
        assertEquals(4, registry.descriptors().size());
        for (String id : new String[]{"web-driver", "database-driver", "ssh-driver", "mail-driver"}) {
            DriverDescriptor descriptor = registry.descriptor(id);
            assertNotNull(descriptor, "缺少内置驱动: " + id);
            assertEquals(id, descriptor.key());
            assertFalse(descriptor.key().contains("@"), "驱动身份不允许带版本");
            assertNotNull(descriptor.getConnectorId());
            assertTrue(descriptor.isDefaultDriver());
        }
        assertEquals("web-driver", registry.defaultFor("web-connector").getId());
        assertEquals(1, registry.forConnector("mail-connector").size());
    }

    @Test
    void configuredDriverOverridesCodeDeclaredOne() {
        MucpConfig config = config();
        MucpCatalog.Driver override = new MucpCatalog.Driver();
        override.setId("web-driver");
        override.setConnectorId("web-connector");
        override.setClassName("com.omni.framework.mucp.driver.builtin.BuiltinWebDriver");
        override.setSource(MucpCatalog.SOURCE_BUILTIN);
        override.setDefaultDriver(true);
        override.setOrigin(MucpCatalog.SOURCE_CONFIG);
        override.getOptions().put("remark", "从 application.yml 覆盖");
        config.getCatalog().addDriver(override);

        DriverRegistry registry = new DefaultDriverRegistry(config);
        assertNotNull(registry.descriptor("web-driver").getDriver());
    }

    @Test
    void classpathDriverIsInstantiatedFromConfig() {
        MucpConfig config = config();
        MucpCatalog.Driver custom = new MucpCatalog.Driver();
        custom.setId("test-reflection-driver");
        custom.setConnectorId("web-connector");
        custom.setClassName("com.omni.framework.mucp.fixtures.TestDriver");
        custom.setSource("classpath");
        config.getCatalog().addDriver(custom);

        DriverRegistry registry = new DefaultDriverRegistry(config);
        assertEquals(5, registry.descriptors().size());
        assertEquals("com.omni.framework.mucp.fixtures.TestDriver",
                registry.descriptor("test-reflection-driver").getClassName());
        assertNotNull(registry.driver("test-reflection-driver"));
    }

    @Test
    void customBuilderOverridesSinglePhaseWithoutChangingFlow() throws Exception {
        MucpConfig config = config();
        final List<String> phases = new ArrayList<String>();
        DefaultConnectionBuilder custom = new DefaultConnectionBuilder(config) {
            @Override
            protected com.omni.framework.mucp.probe.ProbeVerdict probe(EndpointFacts facts)
                    throws MucpException {
                phases.add("PROBE");
                return super.probe(facts);
            }

            @Override
            protected EndpointFacts settle(EndpointFacts facts,
                                           com.omni.framework.mucp.probe.ProbeVerdict verdict) {
                phases.add("SETTLE");
                return super.settle(facts, verdict);
            }

            @Override
            protected MucpConnection connect(EndpointFacts facts,
                                            com.omni.framework.mucp.probe.ProbeVerdict verdict,
                                            com.omni.framework.mucp.driver.MucpDriver driver)
                    throws MucpException {
                phases.add("CONNECT");
                return super.connect(facts, verdict, driver);
            }
        };

        EndpointFacts facts = config.getFacts().get("github");
        assertNotNull(custom.build(facts));
        // 骨架顺序由抽象类固定：覆写只换实现，不改"谁先谁后"
        assertEquals(Arrays.asList("PROBE", "SETTLE", "CONNECT"), phases);
    }

    @Test
    void builderDoesNotPreloadDriverClass() throws Exception {
        MucpConfig config = config();
        MucpCatalog.Driver counting = new MucpCatalog.Driver();
        counting.setId(CountingDriver.ID);
        counting.setConnectorId("web-connector");
        counting.setClassName(CountingDriver.class.getName());
        counting.setSource("classpath");
        config.getCatalog().addDriver(counting);
        config.setDriverRegistry(new DefaultDriverRegistry(config));
        CountingDriver.reset();

        MucpConnection connector = new MucpSessionBuilder(config)
                .connect("mucp:web//localhost:18080?connector=web-connector&driver=" + CountingDriver.ID);

        assertNotNull(connector);
        // 编排层只确认驱动实例存在；类加载由 MucpDriver.getConnection 在建连时触发
        assertEquals(1, CountingDriver.loadCallsAtConnect, "建连前不应有预加载");
        assertEquals(1, CountingDriver.loadCalls, "整条链只加载一次");
        // 授权步骤由骨架执行：夹具显式声明不走，连接上留下的是 NONE 而不是空缺
        assertEquals(AuthMode.NONE, connector.auth().mode());
    }

    @Test
    void customDriverInheritsAuthPipelineFromSkeleton() throws Exception {
        MucpConfig config = config();
        // 直接驱动建连，绕开探测；独立 RuntimeOptions 默认 LIVE，避开 mock 策略装饰
        RuntimeOptions live = new RuntimeOptions();
        // 不联网的策略：只验证骨架是否真的执行了 AUTH 这一步
        config.authStrategyRegistry().register(new AuthStrategy() {
            @Override
            public String id() {
                return "fixed-key";
            }

            @Override
            public AuthState login(MucpUrl url, com.omni.framework.mucp.auth.Credential credential) {
                return AuthState.of(AuthScheme.API_KEY, "k-123", "X-Corp-Key", null, 0L);
            }
        });
        TestDriver driver = new TestDriver();
        driver.bind(live, config.authStrategyRegistry(), null);
        MucpConnection connection = driver.getConnection(
                MucpUrl.parse("mucp:web//localhost:18080?auth=fixed-key"), null);

        // 驱动只实现了 openNative：解析、登录、携带方式全部来自骨架
        assertEquals(AuthMode.LOGIN, connection.auth().mode());
        assertEquals("fixed-key", connection.auth().strategy().id());
        assertEquals(AuthScheme.API_KEY, connection.auth().state().scheme());
        assertEquals("k-123", connection.auth().state().value());
        connection.close();
    }

    @Test
    void classpathDriverWithMismatchedIdentityIsRejected() {
        MucpConfig config = config();
        MucpCatalog.Driver mismatched = new MucpCatalog.Driver();
        // 配置想把它当另一个 id 用，但注解里声明的是 test-reflection-driver
        mismatched.setId("renamed-driver");
        mismatched.setConnectorId("web-connector");
        mismatched.setClassName("com.omni.framework.mucp.fixtures.TestDriver");
        mismatched.setSource("classpath");
        config.getCatalog().addDriver(mismatched);

        MucpException exception = assertThrows(MucpException.class, () -> new DefaultDriverRegistry(config));
        assertEquals(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, exception.getCode());
        assertTrue(exception.getMessage().contains("身份与配置不一致"), exception.getMessage());
    }

    @Test
    void downloadDriverWithoutIntegrityIsRejected() {
        MucpConfig config = config();
        MucpCatalog.Driver bad = new MucpCatalog.Driver();
        bad.setId("bad-download");
        bad.setConnectorId("web-connector");
        bad.setClassName("com.omni.framework.mucp.fixtures.TestDriver");
        bad.setSource("download");
        bad.setLocation("https://example.com/driver.jar");
        config.getCatalog().addDriver(bad);

        MucpException exception = assertThrows(MucpException.class, () -> new DefaultDriverRegistry(config));
        assertEquals(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED, exception.getCode());
    }

    @Test
    void tamperedDriverSignatureIsRejected() {
        MucpCatalog.Driver spec = new MucpCatalog.Driver();
        spec.setId("signed-driver");
        spec.setConnectorId("web-connector");
        spec.setClassName("com.example.Driver");
        spec.setSource("download");
        spec.setLocation("https://example.com/driver.jar");
        spec.setSha256(repeat('a', 64));
        spec.setSignature(Hashes.hmacSha256(new DriverDescriptor(spec, null).signedContent(), SECRET));
        IntegrityVerifier.verify(new DriverDescriptor(spec, null), SECRET);

        spec.setLocation("https://evil.example.com/driver.jar");
        MucpException exception = assertThrows(MucpException.class,
                () -> IntegrityVerifier.verify(new DriverDescriptor(spec, null), SECRET));
        assertEquals(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED, exception.getCode());
    }

    @Test
    void plaintextCredentialRefIsRejected() {
        Properties props = new Properties();
        props.setProperty("credential", "plaintext-must-be-rejected");
        MucpException exception = assertThrows(MucpException.class,
                () -> new MucpSessionBuilder(config()).connect("mucp:github//github.com:443", props));
        assertEquals(MucpErrorCode.MUCP_AUTH_REQUIRED, exception.getCode());
    }

    @Test
    void adhocConnectResolvesFromPortFingerprint() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        // 不写系统名，只给 host:port：靠端口指纹判定小类与连接器
        MucpConnection connection = builder.connect("10.0.0.5:3306", credential("vault://test/mysql"));
        assertEquals("database-connector", connection.connectorType());
        assertEquals("mysql", connection.systemType());
        connection.close();
        builder.sessionManager().closeAll();
    }

    @Test
    void serviceLoaderDiscoversFourConnectors() {
        ConnectorRegistry registry = new ServiceLoaderConnectorRegistry(new RuntimeOptions());
        assertEquals(4, registry.all().size());
        assertEquals(1, registry.findBySystemType("ssh").size());
        assertEquals(1, registry.findByProtocol("https").size());
    }

    @Test
    void capabilityInvocationReturnsMockData() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        for (Map.Entry<String, EndpointFacts> entry : config.getFacts().entrySet()) {
            EndpointFacts resolved = entry.getValue();
            String connectorId = resolved.getConnectorId();
            MucpSession session = builder.build(resolved);

            String capability;
            Map<String, String> params = new HashMap<String, String>();
            if ("web-connector".equals(connectorId)) {
                capability = "fetchPage";
                params.put("url", resolved.getHomeUrl());
            } else if ("database-connector".equals(connectorId)) {
                capability = "query";
                params.put("sql", "SELECT 1 AS ok");
            } else if ("ssh-connector".equals(connectorId)) {
                capability = "exec";
                params.put("command", "echo mucp-ok");
            } else {
                capability = "listMessages";
                params.put("folder", "INBOX");
            }

            MucpConnection connection = session.connection();
            CapabilityInvocation invocation = connection.statement().invoke(capability, params);
            assertTrue(invocation.isSuccess(), "能力调用失败: " + connectorId);
            assertEquals(capability, invocation.getCapability());
            assertEquals(connectorId, invocation.getConnectorId());
            assertEquals(session.getSessionId(), invocation.getSessionId());
            assertEquals(Boolean.TRUE, ((Map<?, ?>) invocation.getData()).get("mock"));
            connection.close();
        }
        builder.sessionManager().closeAll();
    }

    @Test
    void unsupportedCapabilityIsRejected() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        MucpConnection connection = builder.connect("mucp:github//github.com:443", credential("vault://test/github"));
        MucpException exception = assertThrows(MucpException.class,
                () -> connection.statement().invoke("dropTable",
                        Collections.<String, String>emptyMap()));
        assertEquals(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED, exception.getCode());
        connection.close();
        builder.sessionManager().closeAll();
    }

    @Test
    void capabilityCallIsRejectedOnClosedConnection() {
        MucpConfig config = config();
        config.runtime().setMock(true);
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        MucpConnection connection = builder.connect("mucp:github//github.com:443",
                credential("vault://test/github"));
        CapabilityStatement statement = connection.statement();
        assertNotNull(statement, "连接必须交出能力语句");
        connection.close();
        // 连接只管生命周期：关闭后能力调用由连接器统一拒绝，不由连接各自判断
        MucpException exception = assertThrows(MucpException.class,
                () -> statement.invoke("fetchPage"));
        assertEquals(MucpErrorCode.MUCP_SESSION_EXPIRED, exception.getCode());
        builder.sessionManager().closeAll();
        config.close();
    }

    @Test
    void statementHoldsConnectionAndClosesIndependently() {
        MucpConfig config = config();
        config.runtime().setMock(true);
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        MucpConnection connection = builder.connect("mucp:github//github.com:443",
                credential("vault://test/github"));

        CapabilityStatement first = connection.statement();
        assertEquals(connection, first.connection(), "语句必须持有连接");
        assertTrue(first.invoke("fetchPage").isSuccess());

        first.close();
        assertTrue(first.isClosed());
        assertTrue(connection.isOpen(), "关闭语句不能关闭连接");
        MucpException closed = assertThrows(MucpException.class, () -> first.invoke("fetchPage"));
        assertEquals(MucpErrorCode.MUCP_SESSION_EXPIRED, closed.getCode());

        // 语句可重复创建：关掉一条不影响连接再开下一条
        CapabilityStatement second = connection.statement();
        assertTrue(second.invoke("fetchPage").isSuccess(), "连接仍可用，能开新语句");
        second.close();
        connection.close();
        builder.sessionManager().closeAll();
        config.close();
    }

    @Test
    void closedSessionIsRejected() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        MucpSession session = builder.build("mucp:github//github.com:443", credential("vault://test/github"));
        String sessionId = session.getSessionId();
        builder.sessionManager().close(sessionId);
        assertThrows(MucpException.class, () -> builder.sessionManager().get(sessionId));
        // 会话关闭后，即使拿着 id 也取不到可执行能力的门面
        assertThrows(MucpException.class, () -> builder.session(sessionId));
    }

    @Test
    void malformedUrlIsRejected() {
        MucpSessionBuilder builder = new MucpSessionBuilder(config());
        MucpException exception = assertThrows(MucpException.class,
                () -> builder.build("foo://not-a-mucp-url", credential("vault://test/github")));
        assertEquals(MucpErrorCode.MUCP_URL_INVALID, exception.getCode());
    }

    @Test
    void connectorManifestsCarryNoDriverDistributionInfo() {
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
    void authStrategyCanBeLoadedByClassName() {
        MucpConfig config = config();
        config.getCatalog().addAuthStrategy(authStrategy("test-oauth2",
                "com.omni.framework.mucp.fixtures.TestAuthStrategy"));
        config.refreshAuthStrategies();

        DefaultAuthStrategyRegistry registry = new DefaultAuthStrategyRegistry(config);
        AuthStrategy strategy = registry.get("test-oauth2");
        assertEquals("test-oauth2", strategy.id());
        assertEquals("form-cookie", registry.get("form-cookie").id());
        assertTrue(registry.get("basic").highRisk());
        // 未知 id 必须报错，不能静默回落到某个内置策略
        assertThrows(MucpException.class, () -> registry.get("no-such-strategy"));
    }

    @Test
    void authCarrierFillsBySchemeAndAcceptsCustomCarrier() throws Exception {
        assertCarried(AuthState.of(AuthScheme.COOKIE, "sid=abc", null, 0L), "Cookie", "sid=abc");
        assertCarried(AuthState.of(AuthScheme.BEARER, "tk-1", null, 0L),
                "Authorization", "Bearer tk-1");
        // Basic 的值只存 base64，前缀由携带方式补，不会拼两次
        assertCarried(AuthState.of(AuthScheme.BASIC, "dTpw", null, 0L),
                "Authorization", "Basic dTpw");
        assertCarried(AuthState.of(AuthScheme.API_KEY, "k-1", "X-Corp-Key", null, 0L),
                "X-Corp-Key", "k-1");

        // 没有可填充的值：请求保持原样
        AuthRequest none = AuthRequest.of("GET", "https://example.com");
        AuthCarrier.byScheme().carry(none, AuthState.none());
        assertTrue(none.headers().isEmpty());

        // 自定义携带方式：签名要多个头，也要能加 query——默认实现做不到，扩展点可以
        AuthRequest signed = AuthRequest.of("POST", "https://api.example.com/orders");
        AuthCarrier custom = (request, state) -> {
            request.header("X-Date", "2026-12-04T08:00:00Z");
            request.header("Authorization", "HMAC " + state.value());
            request.query("sig", "abc");
        };
        custom.carry(signed, AuthState.of(AuthScheme.CUSTOM, "secret", null, 0L));
        assertEquals("HMAC secret", signed.header("Authorization"));
        assertEquals("2026-12-04T08:00:00Z", signed.header("X-Date"));
        assertEquals("https://api.example.com/orders?sig=abc", signed.resolvedTarget());

        // CUSTOM 没有默认携带方式：必须由策略自带，否则明确报错而不是静默放过
        assertThrows(MucpException.class, () -> AuthCarrier.byScheme()
                .carry(AuthRequest.of("GET", "https://example.com"),
                        AuthState.of(AuthScheme.CUSTOM, "secret", null, 0L)));
    }

    private static void assertCarried(AuthState state, String name, String expected) throws Exception {
        AuthRequest request = AuthRequest.of("GET", "https://example.com");
        AuthCarrier.byScheme().carry(request, state);
        assertEquals(expected, request.header(name));
    }

    /** 只实现 request + execute 的新连接器：授权填充、校验与审计由骨架给全。 */
    private static final class SkeletonConnector extends AbstractConnector {
        private AuthRequest lastRequest;
        private int calls;

        SkeletonConnector() {
            super("web-connector");
        }

        @Override
        public String id() {
            return "skeleton-connector";
        }

        @Override
        public ProbeVerdict probe(EndpointFacts facts) {
            return null;
        }

        @Override
        public CapabilityHint describeCapabilities(Endpoint endpoint) {
            return null;
        }

        @Override
        protected String validate(String capability, Map<String, String> params) {
            return params.get("url") == null ? "缺少 url 参数" : null;
        }

        @Override
        protected AuthRequest request(MucpConnection connection, String capability,
                                      Map<String, String> params) {
            AuthRequest request = AuthRequest.of("GET", params.get("url"));
            request.header("X-Skeleton", "1");
            return request;
        }

        @Override
        protected CapabilityInvocation execute(MucpConnection connection, String capability,
                                               Map<String, String> params, AuthRequest request) {
            lastRequest = request;
            calls++;
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("url", params.get("url"));
            data.put("status", 200);
            return CapabilityInvocation.ok(capability, data);
        }
    }

    /** 可控状态序列：锁定骨架对 401 / 403 的分流。 */
    private static final class RejectionConnector extends AbstractConnector {
        private final int[] statuses;
        private int calls;
        private int renewCalls;
        private boolean renewResult = true;

        RejectionConnector(int... statuses) {
            super("web-connector");
            this.statuses = statuses;
        }

        @Override
        public String id() {
            return "rejection-connector";
        }

        @Override
        public ProbeVerdict probe(EndpointFacts facts) {
            return null;
        }

        @Override
        public CapabilityHint describeCapabilities(Endpoint endpoint) {
            return null;
        }

        @Override
        protected CapabilityInvocation execute(MucpConnection connection, String capability,
                                               Map<String, String> params, AuthRequest request) {
            int status = statuses[Math.min(calls, statuses.length - 1)];
            calls++;
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("status", status);
            return CapabilityInvocation.ok(capability, data);
        }

        @Override
        protected boolean renew(MucpConnection connection) {
            renewCalls++;
            return renewResult;
        }
    }

    @Test
    void newConnectorInheritsFullInvokePipelineFromSkeleton() {
        SkeletonConnector connector = new SkeletonConnector();
        MucpUrl url = MucpUrl.parse("mucp:github://github.com?auth=token-header");
        AuthContext auth = AuthContext.login(
                AuthState.of(AuthScheme.BEARER, "tk-1", null, 0L),
                new FormLoginStrategy("token-header"));
        MucpConnection connection = new DefaultConnection(url, "handle", null, connector,
                new RuntimeOptions(), auth);

        CapabilityInvocation result = connection.statement().invoke("fetchPage",
                Collections.singletonMap("url", "https://example.com"));
        assertTrue(result.isSuccess());
        assertEquals("skeleton-connector", result.getConnectorId());
        assertTrue(result.getElapsedMs() >= 0);
        // 子类只写了请求骨架，Bearer 头是骨架按方案填的
        assertEquals("1", connector.lastRequest.header("X-Skeleton"));
        assertEquals("Bearer tk-1", connector.lastRequest.header("Authorization"));
        assertEquals(1, connector.calls);

        // 校验钩子与能力名校验也在骨架里
        CapabilityInvocation invalid = connection.statement().invoke("fetchPage",
                Collections.<String, String>emptyMap());
        assertFalse(invalid.isSuccess());
        assertThrows(MucpException.class, () -> connection.statement().invoke("noSuch",
                Collections.singletonMap("url", "https://example.com")));
    }

    @Test
    void authRejectionOnlyRetriesOn401() throws Exception {
        MucpUrl url = MucpUrl.parse("mucp:github://github.com");

        RejectionConnector forbidden = new RejectionConnector(403, 200);
        MucpConnection c1 = new DefaultConnection(url, "handle", null, forbidden,
                new RuntimeOptions(), AuthContext.none());
        CapabilityInvocation denied = c1.statement().invoke("fetchPage");
        assertFalse(denied.isSuccess());
        assertTrue(denied.getError().contains("403"));
        assertEquals(1, forbidden.calls, "403 不重发");
        assertEquals(0, forbidden.renewCalls, "403 不续期");

        RejectionConnector recovered = new RejectionConnector(401, 200);
        MucpConnection c2 = new DefaultConnection(url, "handle", null, recovered,
                new RuntimeOptions(), AuthContext.none());
        assertTrue(c2.statement().invoke("fetchPage").isSuccess());
        assertEquals(2, recovered.calls);
        assertEquals(1, recovered.renewCalls);

        RejectionConnector stillRejected = new RejectionConnector(401, 401);
        MucpConnection c3 = new DefaultConnection(url, "handle", null, stillRejected,
                new RuntimeOptions(), AuthContext.none());
        CapabilityInvocation failed = c3.statement().invoke("fetchPage");
        assertFalse(failed.isSuccess());
        assertTrue(failed.getError().contains("first=401, second=401"));
        assertEquals(2, stillRejected.calls, "只重试一次");
        assertEquals(1, stillRejected.renewCalls);
    }

    @Test
    void mockUsesStrategyWithoutOverridingAuthenticate() throws Exception {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        MucpSession session = builder.build(config.getFacts().get("github"));
        MucpConnection connection = session.connection();

        assertEquals(AuthMode.LOGIN, connection.auth().mode());
        assertEquals("mock", connection.auth().strategy().id());
        assertEquals(AuthScheme.COOKIE, connection.auth().state().scheme());
        assertEquals("mucp-mock-session=1", connection.auth().state().value());

        assertThrows(NoSuchMethodException.class, () -> BuiltinWebDriver.class.getDeclaredMethod(
                "authenticate", MucpUrl.class, Credential.class, Object.class));
        assertTrue(java.lang.reflect.Modifier.isFinal(AbstractDriver.class
                .getDeclaredMethod("authenticate", MucpUrl.class, Credential.class, Object.class)
                .getModifiers()));

        builder.sessionManager().closeAll();
        config.close();
    }

    @Test
    void connectionHoldsSessionIdNotSessionObject() throws Exception {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        MucpSession session = builder.build(config.getFacts().get("github"));
        MucpConnection connection = session.connection();

        assertEquals(session.getSessionId(), connection.sessionId());
        assertThrows(NoSuchFieldException.class,
                () -> DefaultConnection.class.getDeclaredField("session"));
        assertThrows(NoSuchMethodException.class,
                () -> MucpConnection.class.getDeclaredMethod("session"));

        builder.sessionManager().closeAll();
        config.close();
    }

    @Test
    void authContextRenewsAndWritesBackToHandle() throws Exception {
        final int[] calls = {0};
        AuthStrategy renewing = new AuthStrategy() {
            @Override
            public String id() {
                return "renewing";
            }

            @Override
            public AuthState login(MucpUrl url, Credential credential) {
                return AuthState.of(AuthScheme.BEARER, "old", null, 0L);
            }

            @Override
            public AuthState renew(MucpUrl url, Credential credential, AuthState expired) {
                calls[0]++;
                return AuthState.of(AuthScheme.BEARER, "new", null, 0L);
            }
        };
        AtomicReference<AuthState> holder = new AtomicReference<AuthState>(
                AuthState.of(AuthScheme.BEARER, "old", null, 0L));
        MucpUrl url = MucpUrl.parse("mucp:github://github.com");
        Credential credential = new Credential("vault://test/renew",
                Credential.Type.PASSWORD, "u", "p");
        AuthContext context = AuthContext.login(holder.get(), renewing, url, credential)
                .with(holder::get, holder::set);

        assertTrue(context.renewable());
        AuthState next = context.renew();
        assertEquals("new", next.value());
        assertEquals("new", holder.get().value(), "续期结果必须回填到句柄");
        assertEquals("new", context.state().value(), "连接读到的必须是最新态");
        assertEquals(1, calls[0]);
        // 没有续期输入时是空操作，因此任意连接器都可以无条件调用
        assertEquals(AuthScheme.NONE, AuthContext.none().renew().scheme());
    }

    @Test
    void endpointFactsConvertToUrlWithAllFieldsAndNoRuntimeSwitches() {
        EndpointFacts resolved = config().fact("mysql_demo");

        MucpUrl url = resolved.toUrl();
        assertEquals("database-connector", url.getConnectorId());
        assertEquals("mysql", url.getSystemType());
        assertEquals(resolved.getDriverId(), url.getDriverId());
        assertEquals("vault://test/mysql", url.getCredential());
        assertEquals(resolved.getPort(), url.getPort());
        assertEquals(resolved.getHomeUrl(), url.getHomeUrl());
        // 运行时开关不进传输格式
        assertNull(url.param("mock"));
        assertNull(url.param("timeoutMs"));
        // 驱动类名不再经 URL 传递：唯一来源是驱动自身的 configure(options.driverClass)
        assertNull(url.param("driverClass"));
    }

    @Test
    void pathAndBusinessParamsSurviveIntoUrl() {
        MucpSessionBuilder builder = new MucpSessionBuilder(config());
        MucpConnection connection = builder.connect(
                "mucp:mysql://10.0.0.5:3306/demo?useSSL=false", credential("vault://test/mysql"));
        MucpUrl url = connection.url();
        assertEquals("demo", url.getPath());
        assertEquals("false", url.param("useSSL"));
        // 探测快照是只读标签，不是决策输入
        assertEquals("connector:database-connector", url.param("probeId"));
        connection.close();
        builder.sessionManager().closeAll();
    }

    @Test
    void connectFromEndpointFactsSkipsReResolution() {
        EndpointFacts resolved = config().fact("ssh_demo");
        MucpSessionBuilder builder = new MucpSessionBuilder(config());

        MucpConnection connection = builder.connect(resolved);
        assertEquals("ssh-connector", connection.connectorType());
        assertEquals("linux", connection.systemType());
        connection.close();
        builder.sessionManager().closeAll();
    }

    @Test
    void runtimeOptionsDriveMockWithoutTouchingUrl() {
        MucpConfig config = config();
        config.runtime().setMock(true);
        MucpSessionBuilder builder = new MucpSessionBuilder(config);

        MucpConnection connection = builder.connect(config.fact("github"));
        assertNull(connection.url().param("mock"), "mock 是运行时选项，不应写进 URL");
        CapabilityInvocation invocation = connection.statement().invoke("fetchPage");
        assertTrue(invocation.isSuccess());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) invocation.getData();
        assertEquals(Boolean.TRUE, data.get("mock"));
        connection.close();
        builder.sessionManager().closeAll();
    }

    @Test
    void authStrategyResolvesExplicitThenDomainThenNone() {
        MucpConfig config = config();
        config.getCatalog().addAuthStrategy(authStrategy("test-oauth2",
                "com.omni.framework.mucp.fixtures.TestAuthStrategy"));
        config.getCatalog().setDefaultAuth("github", "basic");
        config.refreshAuthStrategies();
        DefaultAuthStrategyRegistry registry = new DefaultAuthStrategyRegistry(config);

        assertEquals("test-oauth2",
                registry.resolve(MucpUrl.parse("mucp:github://github.com?auth=test-oauth2")).id());
        // 没写 auth 时落到域默认，而不是硬编码的 form-cookie
        assertEquals("basic",
                registry.resolve(MucpUrl.parse("mucp:github://github.com?connector=github")).id());
        // 域也没有默认时落到无认证，不会把数据库端点送去表单登录
        assertEquals(NoAuth.ID,
                registry.resolve(MucpUrl.parse("mucp:mysql://db.internal:3306?connector=nosuch")).id());
        assertThrows(MucpException.class,
                () -> registry.resolve(MucpUrl.parse("mucp:github://github.com?auth=missing")));
    }

    @Test
    void formLoginStrategyIsParameterizedByOptions() {
        FormLoginStrategy strategy = new FormLoginStrategy("corp-sso",
                FormLoginOptions.defaults().loginPath("/sso/login").usernameField("loginName"));
        assertEquals("corp-sso", strategy.id());
        // 参数化策略与内置策略是同一份实现，只是选项不同
        assertEquals("form-cookie",
                new FormLoginStrategy("form-cookie").id());
    }

    @Test
    void configuredTemplateOverridesBuiltinWithoutNewClass() {
        MucpConfig config = config();
        // 同 id 覆盖内置：不写 Java 类，只声明模板
        MucpCatalog.AuthStrategy override = new MucpCatalog.AuthStrategy();
        override.setId("form-cookie");
        override.setTemplate("password");
        config.getCatalog().addAuthStrategy(override);
        config.refreshAuthStrategies();

        AuthStrategy strategy = new DefaultAuthStrategyRegistry(config).get("form-cookie");
        assertTrue(strategy instanceof com.omni.framework.mucp.auth.support.PasswordStrategy,
                "配置层应覆盖内置同名策略");
    }

    @Test
    void abstractDriverResolvesClassFromBandThenDatabaseType() {
        DriverRegistry registry = new DefaultDriverRegistry(config());

        // Web 走 JDK 内置 HttpURLConnection，无第三方依赖
        assertEquals("java.net.HttpURLConnection", registry.driver("web-driver").load().getName());
        // 数据库驱动不写死驱动类：类名由"型号 + 版本段"决定，见 CatalogModelTest
        assertNull(registry.driver("database-driver").load());
        assertEquals("com.jcraft.jsch.JSch", registry.driver("ssh-driver").load().getName());
        assertEquals("jakarta.mail.Session", registry.driver("mail-driver").load().getName());
    }

    private static Properties credential(String credentialRef) {
        Properties props = new Properties();
        props.setProperty("credential", credentialRef);
        return props;
    }

    private MucpCatalog.AuthStrategy authStrategy(String id, String className) {
        MucpCatalog.AuthStrategy strategy = new MucpCatalog.AuthStrategy();
        strategy.setId(id);
        strategy.setClassName(className);
        return strategy;
    }

    private static void addEndpoint(MucpConfig config, String key, String connector,
                                    String system, String version, String host, String credential) {
        MucpConfig.EndpointConfig endpoint = new MucpConfig.EndpointConfig();
        endpoint.setConnector(connector);
        endpoint.setSystem(system);
        endpoint.setVersion(version);
        endpoint.setEndpoint(host);
        endpoint.setCredential(credential);
        config.endpointsForWrite().put(key, endpoint);
    }

    private static String repeat(char c, int times) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < times; i++) {
            builder.append(c);
        }
        return builder.toString();
    }

    private static String readResource(String resource) {
        InputStream in = MucpCoreTest.class.getResourceAsStream(resource);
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
