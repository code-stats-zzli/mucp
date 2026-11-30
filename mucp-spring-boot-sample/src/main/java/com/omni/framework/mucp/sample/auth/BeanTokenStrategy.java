package com.omni.framework.mucp.sample.auth;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.message.AuthResult;

import java.time.Instant;

/** Spring Bean 形式策略示例：由 starter 自动收集并注册，可持有其他 Bean 依赖。 */
public class BeanTokenStrategy implements AuthStrategy {

    @Override
    public String id() {
        return "bean-token";
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) {
        return AuthResult.success(id(), "tokenref://bean-token/" + connection.id(),
                Instant.now().plusSeconds(1800).toString());
    }
}
