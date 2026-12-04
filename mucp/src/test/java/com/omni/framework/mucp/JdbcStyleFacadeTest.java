package com.omni.framework.mucp;

import com.omni.framework.mucp.builder.MucpSessionBuilder;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.driver.MucpDriverManager;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.session.MucpSessionManager;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JDBC 式门面：URL 双形态、活连接、LOAD 去重、会话托管与授权注入。 */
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
        assertEquals(MucpErrorCode.MUCP_URL_INVALID, e.getCode());
        MucpException badPort = assertThrows(MucpException.class, () -> MucpUrl.parse("host:99999"));
        assertEquals(MucpErrorCode.MUCP_URL_INVALID, badPort.getCode());
    }

    @Test
    void bareUrlResolvesByPortFingerprintToLiveConnection() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        // 裸 host:port → 端口指纹补全 mysql → 目录默认 database-driver
        MucpConnection connection = builder.connect("10.0.0.5:3306", credential("vault://test/mysql"));
        assertTrue(connection.isOpen());
        assertNull(connection.session(), "connect 只建连，会话属于会话层");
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
                "mucp:mysql://10.0.0.5:3306/demo?useSSL=false", credential("vault://test/mysql"));
        MucpConnection connection = session.getConnection();
        Map<String, String> params = new HashMap<String, String>();
        params.put("sql", "SELECT 1");
        CapabilityInvocation invocation = connection.statement().invoke("query", params);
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
        MucpConnection connection = builder.connect("10.0.0.6:22", credential("vault://test/ssh"));
        MucpSessionManager sessions = builder.sessionManager();
        MucpSession session = sessions.open(connection);

        String sessionId = session.getSessionId();
        MucpSession got = sessions.get(sessionId);
        assertEquals("linux", got.getSystemType());
        assertNotNull(sessions.connection(sessionId));
        assertSame(connection, sessions.connection(sessionId), "会话与活连接必须 1:1");

        CapabilityInvocation invocation = sessions.invoke(sessionId, "exec",
                Collections.singletonMap("command", "echo ok"));
        assertTrue(invocation.isSuccess());

        sessions.close(sessionId);
        assertThrows(MucpException.class, () -> sessions.get(sessionId));
        config.close();
    }

    @Test
    void loadDriverReusesRegisteredInstance() {
        MucpConfig config = config();
        DriverDescriptor descriptor = config.driverRegistry().descriptor("web-driver");
        // 注册表构建时已登记；加载只按 id 取回同一实例，不再反射第二次
        MucpDriver first = MucpDriverManager.loadDriver("web-driver");
        assertNotNull(first);
        assertEquals("web-driver", descriptor.getId());
        assertSame(first, MucpDriverManager.loadDriver(first.getClass().getName()));
        assertEquals("java.net.HttpURLConnection", first.load().getName());
        config.close();
    }

    @Test
    void authStateLandsInSessionForDataPlane() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        MucpSession session = builder.build("mucp:github//github.com:443",
                credential("vault://test/github"));
        MucpConnection connection = session.getConnection();
        assertNotNull(session.getAuthScheme());
        assertNotNull(session.getAuthTokenRef());
        // 授权态是连接上的一个对象，方案/引用/有效期都从它取
        assertEquals(session.getAuthTokenRef(), connection.authState().tokenRef());
        assertEquals(session.getAuthScheme(), connection.authState().scheme().code());
        connection.close();
        builder.sessionManager().closeAll();
        config.close();
    }

    @Test
    void propsCanOverrideHintAndDriver() {
        MucpConfig config = config();
        MucpSessionBuilder builder = new MucpSessionBuilder(config);
        // URL 只有 host:port，props 显式给 system
        Properties props = credential("vault://test/mysql");
        props.setProperty("systemType", "mysql");
        MucpConnection connection = builder.connect("127.0.0.1:3306", props);
        assertEquals("mysql", connection.systemType());
        assertEquals("database-connector", connection.connectorType());
        connection.close();
        builder.sessionManager().closeAll();
        config.close();
    }

    private static Properties credential(String credentialRef) {
        Properties props = new Properties();
        props.setProperty("credential", credentialRef);
        return props;
    }
}
