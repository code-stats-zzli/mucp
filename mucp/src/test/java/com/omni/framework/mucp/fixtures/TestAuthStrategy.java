package com.omni.framework.mucp.fixtures;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

import java.time.Instant;

/** 测试用自定义授权策略：验证 authStrategies className 反射加载路径。 */
public class TestAuthStrategy implements AuthStrategy {

    public static final String ID = "test-oauth2";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url,
                                   ConnectorConfig config) {
        return AuthResult.success(ID, "tokenref://test-oauth2/" + url.getHost(),
                Instant.now().plusSeconds(600).toString());
    }
}
