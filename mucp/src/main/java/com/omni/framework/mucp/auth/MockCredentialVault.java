package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

/**
 * 凭证保险库的 mock 装饰：mock 运行时补齐占位凭证，真实运行时保持严格。
 *
 * <p>mock 兜底属于"凭证从哪来"的职责，放在这里而不是登录逻辑里。
 * 开关只有 {@code RuntimeOptions} 一个来源，一次 mock 开关不会污染整条授权链。</p>
 */
public class MockCredentialVault implements CredentialVault {

    private static final String MOCK_SECRET = "mock-secret-not-a-real-credential";

    private final CredentialVault delegate;
    private final boolean mock;

    public MockCredentialVault(CredentialVault delegate, boolean mock) {
        this.delegate = delegate;
        this.mock = mock;
    }

    @Override
    public Credential resolve(String credentialRef) throws MucpException {
        if (credentialRef == null || credentialRef.trim().isEmpty()) {
            if (mock) {
                return new Credential("vault://mock", Credential.Type.PASSWORD, "mock-user", MOCK_SECRET);
            }
            throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED, "缺少 credential 引用");
        }

        // 引用本身非法（明文、格式错、配置里没有）一律拒绝：mock 只补"缺值"，不掩盖"错值"
        Credential credential = delegate.resolve(credentialRef);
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
}
