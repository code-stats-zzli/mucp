package com.omni.framework.mucp.session;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.message.SystemDescriptor;

/** 会话生命周期托管：创建、读取、过期回收、关闭。 */
public interface SessionManager {

    MucpSession create(SystemDescriptor descriptor, AuthResult authResult, Endpoint endpoint,
                       String credentialRef, String connectionRef) throws MucpException;

    MucpSession get(String sessionId) throws MucpException;

    void close(String sessionId);

    int activeCount();
}
