package com.omni.framework.mucp.sample.auth;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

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
    public void authenticate(MucpConnector connection, Credential credential, MucpUrl url)
            throws MucpException {
        if (!credential.hasSecret() && !url.isMock()) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED, "oauth2-demo 缺少凭证");
        }
        // 只写入 token 引用，绝不回传凭证或令牌原文
        connection.authorized(id(), "tokenref://oauth2-demo/" + url.getHost(),
                Instant.now().plusSeconds(3600).toString());
    }
}
