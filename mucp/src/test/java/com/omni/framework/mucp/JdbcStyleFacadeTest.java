package com.omni.framework.mucp;

import com.omni.framework.mucp.builder.MucpSessionBuilder;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.MucpDriverManager;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
import com.omni.framework.mucp.session.MucpSessionManager;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JDBC 式门面：URL 双形态、活连接、LOAD_DRIVER 去重、会话托管与授权注入。 */
class JdbcStyleFacadeTest {

    private MucpConfig config() {
        MucpConfig config = YamlConfigLoader.loadBase("classpath:" + YamlConfigLoader.BUILTIN_CATALOG);
        for (String key : new String[]{"test", "mysql", "ssh", "github", "mail"}) {
            MucpConfig.CredentialConfig copy = new MucpConfig.CredentialConfig();
            copy.setType("PASSWORD");
            copy.setUsername("<YOUR_USER>");
            copy.setSecret("<YOUR_SECRET>");
            config.credentialsForWrite().put(key, copy);
        }
        return YamlConfigLoader.finish(config);
    }

    @Test
    void urlParsesBothBareEndpointAndMucpScheme() {
        MucpUrl bare = MucpUrl.parse("10.0.0.5:3306");
        assertEquals("10.0.0.5", bare.getHost());
        assertEquals(Integer.valueOf(3306), bare.getPort());
        assertNull(bare.getHint());
        assertFalse(bare.isMucpScheme());

        MucpUrl scheme = MucpUrl.parse("mucp:mysql://10.0.0.5:3306/demo?useSSL=false&serverTimezone=UTC");
        assertTrue(scheme.isMucpScheme());
        assertEquals("mysql", scheme.getHint());
        assertEquals("10.0.0.5", scheme.getHost());
        assertEquals(Integer.valueOf(3306), scheme.getPort());
        assertEquals("demo", scheme.getPath());
        assertEquals("false", scheme.getParams().get("useSSL"));
        assertEquals("UTC", scheme.getParams().get("serverTimezone"));

        MucpUrl hint = MucpUrl.parse("mucp:github//github.com");
        assertEquals("github", hint.getHint());
        assertEquals("github.com", hint.getHost());
        assertNull(hint.getPort());
    }

    @Test
    void malformedUrlIsRejected() {
        assertThrows(MucpException.class, () -> MucpUrl.parse(""));
        MucpException e = assertThrows(MucpException.class, () -> MucpUrl.parse("mucp:://bad"));
        assertEquals(MucpErrorCode.MUCP_EP_NOT_REACHABLE, e.getCode());
        MucpException badPort = assertThrows(MucpException.class, () -> MucpUrl.parse("host:99999"));
        assertEquals(MucpErrorCode.MUCP_EP_NOT_REACHABLE, badPort.getCode());
    }

    @Test
    void bareUrlResolvesByPortFingerprintToLiveConnection() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        // 裸 host:port → 端口指纹补全 mysql → 目录默认 database-driver
        MucpConnector connection = builder.connect("10.0.0.5:3306", "vault://test/mysql");
        assertTrue(connection.isOpen());
        assertNotNull(connection.session());
        assertEquals("database-connector", connection.connectorType());
        assertEquals("mysql", connection.systemType());
        assertNotNull(connection.nativeHandle());
        connection.close();
        assertFalse(connection.isOpen());
        builder.sessionManager().closeAll();
        config.close();
    }

    @Test
    void mucpSchemeUrlExecutesCapability() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        MucpSession session = builder.build(
                "mucp:mysql://10.0.0.5:3306/demo?useSSL=false", "vault://test/mysql");
        MucpConnector connection = session.getConnection();
        Map<String, String> params = new HashMap<String, String>();
        params.put("sql", "SELECT 1");
        CapabilityInvocation invocation = connection.invoke("query", params);
        assertTrue(invocation.isSuccess());
        assertEquals("query", invocation.getCapability());
        assertEquals("database-connector", invocation.getConnectorId());
        assertEquals(session.getSessionId(), invocation.getSessionId());
        connection.close();
        builder.sessionManager().closeAll();
        config.close();
    }

    @Test
    void sessionManagerUnifiesSessionsAndConnections() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        MucpConnector connection = builder.connect("10.0.0.6:22", "vault://test/ssh");
        MucpSessionManager sessions = builder.sessionManager();

        String sessionId = connection.session().getSessionId();
        MucpSession got = sessions.get(sessionId);
        assertEquals("ssh", got.getSystemType());
        assertNotNull(sessions.connector(sessionId));
        assertTrue(sessions.connector(sessionId) == connection, "会话与活连接必须 1:1");

        CapabilityInvocation invocation = sessions.invoke(sessionId, "exec",
                Collections.singletonMap("command", "echo ok"));
        assertTrue(invocation.isSuccess());

        sessions.close(sessionId);
        assertThrows(MucpException.class, () -> sessions.get(sessionId));
        config.close();
    }

    @Test
    void loadDriverDeduplicatesByDriverId() {
        MucpConfig config = config();
        MucpDriverManager manager = new MucpDriverManager(config);
        ResolvedEndpoint resolved = manager.resolve(MucpUrl.parse("mucp:github//github.com:443"), null);
        DriverDescriptor descriptor = manager.load(resolved);
        assertEquals("web-driver", descriptor.getId());
        assertEquals(1, manager.loadedDrivers().size());
        // 再 load 一次不重复
        manager.load(resolved);
        assertEquals(1, manager.loadedDrivers().size());
        config.close();
    }

    @Test
    void authStateLandsInSessionForDataPlane() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        MucpConnector connection = builder.connect("mucp:github//github.com:443", "vault://test/github");
        MucpSession session = connection.session();
        assertNotNull(session.getAuthScheme());
        assertNotNull(session.getAuthTokenRef());
        // 授权态在内存会话里，供连接器注入；tokenRef 不入 params
        assertNotNull(session.getAuthToken());
        connection.close();
        builder.sessionManager().closeAll();
        config.close();
    }

    @Test
    void propsCanOverrideHintAndDriver() {
        MucpConfig config = config();
        MucpDriverManager manager = new MucpDriverManager(config);
        // URL 只有 host:port，props 显式给 system
        Map<String, String> props = new HashMap<String, String>();
        props.put("systemType", "mysql");
        ResolvedEndpoint resolved = manager.resolve(MucpUrl.parse("127.0.0.1:3306"), props);
        assertEquals("mysql", resolved.getSystemKey());
        assertEquals("database-connector", resolved.getConnectorId());
        assertEquals("database-driver", resolved.getMucpDriverId());
        config.close();
    }
}
