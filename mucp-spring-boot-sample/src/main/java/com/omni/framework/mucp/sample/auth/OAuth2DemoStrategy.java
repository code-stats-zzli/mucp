package com.omni.framework.mucp.sample.auth;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;

import java.time.Instant;

/**
 * 配置驱动示例：在 application.yml 的 mucp.auth-strategies 中声明 className，
 * 由 DefaultAuthStrategyRegistry 反射加载；驱动描述用 authStrategy: oauth2-demo 绑定。
 */
public class OAuth2DemoStrategy implements AuthStrategy {

    @Override
    public String id() {
        return "oauth2-demo";
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config)
            throws MucpException {
        if (!credential.hasSecret() && !config.isMock()) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED, "oauth2-demo 缺少凭证");
        }
        // 只返回 token 引用，绝不回传凭证或令牌原文
        return AuthResult.success(id(), "tokenref://oauth2-demo/" + connection.id(),
                Instant.now().plusSeconds(3600).toString());
    }
}
