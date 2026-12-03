package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 默认认证代理：凭证只在内存中注入连接，日志仅输出脱敏描述。 */
public class DefaultAuthBroker implements AuthBroker {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultAuthBroker.class);
    private static final String MOCK_SECRET = "mock-secret-not-a-real-credential";

    private final CredentialVault vault;
    private final boolean mock;
    private final DefaultAuthStrategyRegistry strategies;

    public DefaultAuthBroker(CredentialVault vault, boolean mock, DefaultAuthStrategyRegistry strategies) {
        this.vault = vault;
        this.mock = mock;
        this.strategies = strategies;
    }

    @Override
    public Credential credential(String credentialRef) throws MucpException {
        if (credentialRef == null || credentialRef.trim().isEmpty()) {
            if (mock) {
                return new Credential("vault://mock", Credential.Type.PASSWORD, "mock-user", MOCK_SECRET);
            }
            throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED, "缺少 credential 引用");
        }
        Credential credential = vault.resolve(credentialRef);
        if (!credential.hasSecret()) {
            if (mock) {
                return new Credential(credential.getRef(), credential.getType(),
                        credential.getUsername(), MOCK_SECRET);
            }
            throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED,
                    "凭证引用 " + credentialRef + " 尚未填写真实凭证");
        }
        return credential;
    }

    @Override
    public AuthResult authenticate(MucpDriver driver, Object nativeHandle, Credential credential, MucpUrl url)
            throws MucpException {
        AuthStrategy strategy = strategyOf(url);
        LOG.info("auth driver={} endpoint={} strategy={} credential={}",
                driver.id(), url.getHost() + ":" + url.getPort(),
                strategy == null ? "driver-native" : strategy.id(),
                credential == null ? "-" : credential.describe());

        AuthResult result = strategy != null
                ? strategy.authenticate(nativeHandle, credential, url)
                : driver.authenticate(nativeHandle, credential, url);
        if (result == null || !result.isSuccess()) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "认证失败 driver=" + driver.id() + " endpoint=" + url.getHost() + ":" + url.getPort());
        }
        return result;
    }

    /** URL 上写了 auth 才用策略；没写就交给驱动自己的授权逻辑。 */
    private AuthStrategy strategyOf(MucpUrl url) {
        String auth = url.getAuth();
        if (auth == null || auth.trim().isEmpty()) {
            return null;
        }
        return strategies.get(auth);
    }
}
