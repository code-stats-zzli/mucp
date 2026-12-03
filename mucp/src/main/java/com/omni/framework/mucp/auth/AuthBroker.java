package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

/** 认证代理：解析凭证引用 → 交驱动或策略执行授权。 */
public interface AuthBroker {

    /** 按引用取凭证；mock 模式下允许空凭证并补齐占位值。 */
    Credential credential(String credentialRef) throws MucpException;

    /** 授权：配置了策略走策略，否则走驱动原生逻辑。返回失败即抛异常。 */
    AuthResult authenticate(MucpDriver driver, Object nativeHandle, Credential credential,
                            MucpUrl url, ConnectorConfig config) throws MucpException;
}
