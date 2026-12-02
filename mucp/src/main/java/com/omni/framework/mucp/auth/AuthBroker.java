package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;

/** 认证代理：解析凭证引用 → 注入驱动 → 吸收底层授权流程。 */
public interface AuthBroker {

    AuthResult authenticate(MucpDriver driver, Connection connection,
                            String credentialRef, ConnectorConfig config) throws MucpException;
}
