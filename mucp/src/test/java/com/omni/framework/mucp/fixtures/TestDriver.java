package com.omni.framework.mucp.fixtures;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.message.CapabilityInvocation;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 测试用自定义驱动：验证 classpath 反射加载路径。 */
public class TestDriver implements MucpConnector {

    public static final String TEST_ID = "test-reflection-driver";

    @Override
    public String id() {
        return TEST_ID;
    }

    @Override
    public List<String> protocols() {
        return Arrays.asList("test-protocol");
    }

    @Override
    public List<String> systemTypes() {
        return Arrays.asList("test-system");
    }

    @Override
    public SystemDescriptor probe(Endpoint endpoint, ConnectorConfig config) {
        return new SystemDescriptor("test-system", "test-protocol", id(), 60);
    }

    @Override
    public Connection connect(Endpoint endpoint, ConnectorConfig config) {
        return new ManagedConnection(id(), endpoint, "test-handle");
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) {
        return AuthResult.success("test", "tokenref://test/" + connection.id(), null);
    }

    @Override
    public CapabilityHint describeCapabilities(Connection connection) {
        return new CapabilityHint("test-system", id(), Arrays.asList("probe"));
    }

    @Override
    public CapabilityInvocation invoke(Connection connection, String capability,
                                                                        Map<String, String> params, ConnectorConfig config) {
        return CapabilityInvocation.ok(capability,
                java.util.Collections.singletonMap("driver", TEST_ID));
    }

    @Override
    public void close(Connection connection) {
    }

    @Override
    public ConnectorManifest manifest() {
        return null;
    }
}
