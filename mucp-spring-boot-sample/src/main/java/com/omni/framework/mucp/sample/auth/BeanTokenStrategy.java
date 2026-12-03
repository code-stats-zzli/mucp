package com.omni.framework.mucp.sample.auth;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

import java.time.Instant;

/** Spring Bean 形式策略示例：由 starter 自动收集并注册，可持有其他 Bean 依赖。 */
public class BeanTokenStrategy implements AuthStrategy {

    @Override
    public String id() {
        return "bean-token";
    }

    @Override
    public AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url,
                                   ConnectorConfig config) {
        return AuthResult.success(id(), "tokenref://bean-token/" + url.getHost(),
                Instant.now().plusSeconds(1800).toString());
    }
}
