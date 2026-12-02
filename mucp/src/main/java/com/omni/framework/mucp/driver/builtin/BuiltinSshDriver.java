package com.omni.framework.mucp.driver.builtin;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.Endpoint;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/** SSH 内置驱动：JSch 会话建立与密码授权。 */
public class BuiltinSshDriver extends AbstractDriver {

    @Override
    public String id() {
        return "ssh-driver";
    }

    @Override
    public String connectorType() {
        return "ssh-connector";
    }

    @Override
    public String version() {
        return "1.0.0";
    }

    @Override
    public List<String> systemTypes() {
        return Arrays.asList("ssh", "linux", "unix");
    }

    @Override
    public List<String> protocols() {
        return Arrays.asList("ssh");
    }

    @Override
    public Connection connect(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return new ManagedConnection(connectorType(), endpoint, "mock-ssh-handle");
        }
        try {
            Class.forName("com.jcraft.jsch.JSch");
            JSch jsch = new JSch();
            Session session = jsch.getSession(config.option("ssh.user", "root"),
                    endpoint.getHost(), endpoint.getPort());
            session.setConfig("StrictHostKeyChecking", "no");
            session.setTimeout(config.getTimeoutMs());
            return new ManagedConnection(connectorType(), endpoint, session);
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "JSch 依赖缺失，请为真实模式引入 com.github.mwiede:jsch", e);
        } catch (JSchException e) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "SSH 会话初始化失败: " + endpoint, e);
        }
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return AuthResult.success(credential.getType().name().toLowerCase(),
                    "tokenref://ssh/" + connection.id(),
                    Instant.now().plusSeconds(3600).toString());
        }
        try {
            Session session = (Session) connection.nativeHandle();
            session.setPassword(credential.getSecret());
            session.connect(config.getTimeoutMs());
            return session.isConnected()
                    ? AuthResult.success("password", "sessionref://ssh/" + connection.id(),
                            Instant.now().plusSeconds(3600).toString())
                    : AuthResult.failure("SSH 会话未建立");
        } catch (JSchException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "SSH 认证失败: " + connection.endpoint(), e);
        }
    }

    @Override
    protected void closeNative(Object handle) {
        if (handle instanceof Session) {
            ((Session) handle).disconnect();
        }
    }
}
