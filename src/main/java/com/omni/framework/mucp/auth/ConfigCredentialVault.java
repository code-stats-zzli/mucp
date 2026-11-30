package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

/** 参考实现：从本地测试配置解析凭证（如 vault://test/github → credentials.github）。 */
public class ConfigCredentialVault implements CredentialVault {

    private final RuntimeConfig config;

    public ConfigCredentialVault(RuntimeConfig config) {
        this.config = config;
    }

    @Override
    public Credential resolve(String credentialRef) throws MucpException {
        if (credentialRef == null || credentialRef.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED, "credentialRef 不能为空");
        }
        int slash = credentialRef.lastIndexOf('/');
        if (slash < 0 || slash == credentialRef.length() - 1) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED,
                    "credentialRef 格式非法: " + credentialRef);
        }
        String key = credentialRef.substring(slash + 1);
        RuntimeConfig.CredentialConfig entry = config.getCredentials().get(key);
        if (entry == null) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED,
                    "凭证引用未在配置中找到: " + credentialRef);
        }

        Credential.Type type;
        try {
            type = Credential.Type.valueOf(entry.getType().toUpperCase());
        } catch (IllegalArgumentException e) {
            type = Credential.Type.PASSWORD;
        }
        return new Credential(credentialRef, type, entry.getUsername(),
                entry.hasSecret() ? entry.getSecret() : null);
    }
}
