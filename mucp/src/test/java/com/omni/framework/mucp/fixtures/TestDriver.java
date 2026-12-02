package com.omni.framework.mucp.fixtures;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.Endpoint;

import java.util.Arrays;
import java.util.List;

/** 测试用自定义驱动：验证 classpath 反射加载路径。 */
public class TestDriver extends AbstractDriver {

    public static final String TEST_ID = "test-reflection-driver";

    @Override
    public String id() {
        return TEST_ID;
    }

    @Override
    public String connectorType() {
        return "test-connector";
    }

    @Override
    public String version() {
        return "2.1.0";
    }

    @Override
    public List<String> systemTypes() {
        return Arrays.asList("test-system");
    }

    @Override
    public List<String> protocols() {
        return Arrays.asList("test-protocol");
    }

    @Override
    protected Connection openConnection(Class<?> driverClass, Endpoint endpoint, ConnectorConfig config) {
        return new ManagedConnection(connectorType(), endpoint, "test-handle");
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) {
        return AuthResult.success("test", "tokenref://test/" + connection.id(), null);
    }

    @Override
    protected void closeNative(Object handle) {
    }
}
