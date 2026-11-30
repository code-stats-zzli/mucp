package com.omni.framework.mucp;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectRequest;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;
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
                    ec.getEndpoint(), ec.getPort(), ec.getCredentialRef(), ec.getConnector());
            MucpResult result = runtime.connect(request);

            assertEquals(ec.getConnector(), result.getDescriptor().getConnector());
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
                "github.com", 443, "plaintext-credential-must-be-rejected", "web-connector");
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
    void tamperedManifestIsRejected() {
        ConnectorManifest manifest = JsonUtil.read(
                readResource("/manifests/web-connector.json"), ConnectorManifest.class);
        IntegrityVerifier.verify(manifest, SECRET);

        manifest.setVersion("9.9.9");
        MucpException exception = assertThrows(MucpException.class,
                () -> IntegrityVerifier.verify(manifest, SECRET));
        assertEquals(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED, exception.getCode());
    }

    @Test
    void closedSessionIsRejected() {
        RuntimeConfig config = config();
        MucpRuntime runtime = MucpRuntime.create(config);
        ConnectRequest request = new ConnectRequest("github.com", 443, "vault://test/github", "web-connector");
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
                    ec.getEndpoint(), ec.getPort(), ec.getCredentialRef(), ec.getConnector());
            MucpResult result = runtime.connect(request);

            String connectorId = ec.getConnector();
            String capability;
            Map<String, String> params = new HashMap<String, String>();
            if ("web-connector".equals(connectorId)) {
                capability = "fetchPage";
                params.put("url", "https://" + ec.getEndpoint() + ":" + ec.getPort());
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

            CapabilityInvocation invocation = runtime.invoke(result.getSession().getSessionId(), capability, params);
            assertTrue(invocation.isSuccess(), "能力调用失败: " + connectorId);
            assertEquals(capability, invocation.getCapability());
            assertEquals(connectorId, invocation.getConnectorId());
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
                "github.com", 443, "vault://test/github", "web-connector")).getSession();
        MucpException exception = assertThrows(MucpException.class,
                () -> runtime.invoke(session.getSessionId(), "dropTable", Collections.<String, String>emptyMap()));
        assertEquals(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED, exception.getCode());
        runtime.closeAll();
    }

    @Test
    void invokeOnClosedSessionIsRejected() {
        MucpRuntime runtime = MucpRuntime.create(config());
        MucpSession session = runtime.connect(new ConnectRequest(
                "github.com", 443, "vault://test/github", "web-connector")).getSession();
        runtime.close(session.getSessionId());
        assertThrows(MucpException.class,
                () -> runtime.invoke(session.getSessionId(), "fetchPage", Collections.<String, String>emptyMap()));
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
