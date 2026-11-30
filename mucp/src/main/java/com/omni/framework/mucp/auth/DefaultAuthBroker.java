package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 默认认证代理：凭证只在内存中注入连接器，日志仅输出脱敏描述。 */
public class DefaultAuthBroker implements AuthBroker {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultAuthBroker.class);
    private static final String MOCK_SECRET = "mock-secret-not-a-real-credential";

    private final CredentialVault vault;

    public DefaultAuthBroker(CredentialVault vault) {
        this.vault = vault;
    }

    @Override
    public AuthResult authenticate(MucpConnector connector, Connection connection,
                                   String credentialRef, ConnectorConfig config) throws MucpException {
        Credential credential = vault.resolve(credentialRef);
        if (!credential.hasSecret()) {
            if (config.isMock()) {
                credential = new Credential(credential.getRef(), credential.getType(),
                        credential.getUsername(), MOCK_SECRET);
            } else {
                throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED,
                        "凭证引用 " + credentialRef + " 尚未填写真实凭证（config/mucp-test.yml）");
            }
        }

        LOG.info("auth injecting credential={} connector={} strategy={}",
                credential.describe(), connector.id(),
                config.getAuthStrategy() == null ? "driver-native" : config.getAuthStrategy().id());

        // 授权策略优先：配置或驱动描述注入的策略决定如何获取 token/cookie；
        // 未注入时回落到驱动原生认证逻辑（内置兜底）。
        AuthResult result = config.getAuthStrategy() != null
                ? config.getAuthStrategy().authenticate(connection, credential, config)
                : connector.authenticate(connection, credential, config);
        if (result == null || !result.isSuccess()) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "认证失败 connector=" + connector.id() + " endpoint=" + connection.endpoint());
        }
        return result;
    }
}
