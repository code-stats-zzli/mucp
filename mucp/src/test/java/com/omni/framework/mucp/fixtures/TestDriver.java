package com.omni.framework.mucp.fixtures;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.Endpoint;

/**
 * 测试用自定义驱动：验证 classpath 反射加载与"代码侧自声明"。
 *
 * <p>身份写在注解上：id 唯一 + connector 绑死 + 无版本。配置侧只能覆盖
 * className / source / options，改不动 id 与 connector。</p>
 */
@MucpDriverBinding(id = TestDriver.TEST_ID, connector = "web-connector")
public class TestDriver extends AbstractDriver {

    public static final String TEST_ID = "test-reflection-driver";

    @Override
    public String id() {
        return TEST_ID;
    }

    @Override
    public String connectorType() {
        return "web-connector";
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
