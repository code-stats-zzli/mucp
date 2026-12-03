package com.omni.framework.mucp.driver.builtin;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.Properties;

/** SSH 内置驱动：JSch 会话建立，连接成功即授权成功。 */
@MucpDriverBinding(id = "ssh-driver", connector = "ssh-connector", defaultDriver = true)
public class BuiltinSshDriver extends AbstractDriver {

    @Override
    public String id() {
        return "ssh-driver";
    }

    @Override
    public String connectorType() {
        return "ssh-connector";
    }

    /** SSH 默认驱动类：JSch。 */
    @Override
    protected String defaultDriverClass() {
        return "com.jcraft.jsch.JSch";
    }

    @Override
    protected Object openNative(Class<?> driverClass, MucpUrl url, Properties props, Credential credential)
            throws MucpException {
        if (isMock(props)) {
            return "mock-ssh-handle";
        }
        String user = credential == null || credential.getUsername() == null
                ? prop(props, "ssh.user", "root") : credential.getUsername();
        try {
            JSch jsch = new JSch();
            Session session = jsch.getSession(user, url.getHost(), url.getPort());
            session.setConfig("StrictHostKeyChecking", "no");
            session.setTimeout(timeout(props));
            if (credential != null) {
                session.setPassword(credential.getSecret());
            }
            session.connect(timeout(props));
            return session;
        } catch (JSchException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "SSH 连接失败: " + url.getHost() + ":" + url.getPort(), e);
        }
    }

    @Override
    protected AuthResult authorize(Object nativeHandle, Credential credential, MucpUrl url) {
        return AuthResult.success("password", "sessionref://ssh/" + url.getHost() + ":" + url.getPort());
    }

    @Override
    protected void closeNative(Object nativeHandle) {
        if (nativeHandle instanceof Session) {
            ((Session) nativeHandle).disconnect();
        }
    }
}
