package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 默认授权执行器：按方案登录，凭证只在内存中流转，日志仅输出脱敏描述。 */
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
    public AuthStrategy strategy(MucpUrl url) throws MucpException {
        String auth = url.getAuth();
        if (auth == null || auth.trim().isEmpty()) {
            // 未指定方案：走内置常规网站方案（默认前置 + 默认后置）
            return url.isMock() ? null : strategies.get("form-cookie");
        }
        return strategies.get(auth);
    }

    @Override
    public LoginInfo login(MucpUrl url, Credential credential) throws MucpException {
        AuthStrategy strategy = strategy(url);
        if (strategy == null) {
            return LoginInfo.none();
        }
        LOG.info("login endpoint={} strategy={} credential={}",
                url.getHost() + ":" + url.getPort(), strategy.id(),
                credential == null ? "-" : credential.describe());
        LoginInfo info = strategy.login(url, credential);
        LOG.info("login done endpoint={} strategy={} scheme={} tokenRef={}",
                url.getHost() + ":" + url.getPort(), strategy.id(),
                info.getScheme(), info.getTokenRef());
        return info;
    }
}
