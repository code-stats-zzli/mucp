package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpException;

/** 凭证保险库：把 credentialRef 解析为运行时凭证，明文不进入 Agent 上下文。 */
public interface CredentialVault {

    Credential resolve(String credentialRef) throws MucpException;
}
