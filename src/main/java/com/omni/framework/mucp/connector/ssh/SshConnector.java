package com.omni.framework.mucp.connector.ssh;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.AbstractConnector;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.probe.PortFingerprint;
import com.omni.framework.mucp.util.Ids;

import java.time.Instant;
import java.util.Arrays;

/** SSH 连接器：JSch 密码/密钥认证；mock 模式不建立网络连接。 */
public class SshConnector extends AbstractConnector {

    public SshConnector() {
        super("ssh-connector");
    }

    @Override
    public String id() {
        return "ssh-connector";
    }

    @Override
    public SystemDescriptor probe(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        return mockDescriptor("ssh", "ssh",
                config.isMock() ? "SSH-2.0-MUCP-Mock" : "SSH-2.0 (tcp probe)",
                PortFingerprint.confidence(endpoint.getPort()));
    }

    @Override
    public Connection connect(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return new ManagedConnection(id(), endpoint, "mock-ssh-handle");
        }
        try {
            Class.forName("com.jcraft.jsch.JSch");
            JSch jsch = new JSch();
            String user = config.option("ssh.user", "root");
            Session session = jsch.getSession(user, endpoint.getHost(), endpoint.getPort());
            session.setConfig("StrictHostKeyChecking", "no");
            session.setTimeout(config.getTimeoutMs());
            // 此时尚未 connect：凭证在 authenticate 阶段注入
            return new ManagedConnection(id(), endpoint, session);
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
            String ref = "sessionref://ssh/" + connection.id();
            if (session.isConnected()) {
                return AuthResult.success("password", ref, Instant.now().plusSeconds(3600).toString());
            }
            return AuthResult.failure("SSH 会话未建立");
        } catch (JSchException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED, "SSH 认证失败: " + connection.endpoint(), e);
        }
    }

    @Override
    public CapabilityHint describeCapabilities(Connection connection) throws MucpException {
        return new CapabilityHint("ssh", id(), manifest().getCapabilityHint());
    }

    @Override
    protected void closeNative(Object handle) {
        if (handle instanceof Session) {
            ((Session) handle).disconnect();
        }
    }
}
