package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

/** 认证代理：解析凭证引用 → 按 URL 上的 auth 选策略，未指定时走驱动原生授权。 */
public interface AuthBroker {

    /** 按引用取凭证；mock 模式下允许空凭证并补齐占位值。 */
    Credential credential(String credentialRef) throws MucpException;

    /** 授权：URL 指定了策略走策略，否则走驱动原生逻辑。返回失败即抛异常。 */
    AuthResult authenticate(MucpDriver driver, Object nativeHandle, Credential credential, MucpUrl url)
            throws MucpException;
}
