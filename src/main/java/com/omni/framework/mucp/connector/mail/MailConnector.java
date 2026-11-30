package com.omni.framework.mucp.connector.mail;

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

import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;

import java.io.IOException;
import java.net.Socket;
import java.time.Instant;
import java.util.Properties;

/** 邮件连接器：IMAP/IMAPS 认证与会话托管；SMTP 发送由 MCP 层细化。 */
public class MailConnector extends AbstractConnector {

    public MailConnector() {
        super("mail-connector");
    }

    @Override
    public String id() {
        return "mail-connector";
    }

    @Override
    public SystemDescriptor probe(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return mockDescriptor("mail", "imap", "IMAP4rev1 MUCP Mock",
                    PortFingerprint.confidence(endpoint.getPort()));
        }
        Socket socket = new Socket();
        try {
            socket.connect(new java.net.InetSocketAddress(endpoint.getHost(), endpoint.getPort()),
                    config.getTimeoutMs());
            return mockDescriptor("mail", "imap", "IMAP4rev1 (tcp probe)", 85);
        } catch (IOException e) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "邮件端点不可达: " + endpoint, e);
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
                // 幂等关闭
            }
        }
    }

    @Override
    public Connection connect(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return new ManagedConnection(id(), endpoint, "mock-imap-store");
        }
        try {
            Class.forName("jakarta.mail.Session");
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "Jakarta Mail 依赖缺失，请为真实模式引入 com.sun.mail:jakarta.mail", e);
        }
        Properties properties = new Properties();
        properties.put("mail.imaps.ssl.enable", "true");
        properties.put("mail.imaps.timeout", String.valueOf(config.getTimeoutMs()));
        properties.put("mail.imap.timeout", String.valueOf(config.getTimeoutMs()));
        Session session = Session.getInstance(properties);
        return new ManagedConnection(id(), endpoint, session);
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return AuthResult.success("imap-password", "tokenref://mail/" + connection.id(),
                    Instant.now().plusSeconds(3600).toString());
        }
        try {
            Endpoint endpoint = connection.endpoint();
            Session session = (Session) connection.nativeHandle();
            Store store = session.getStore("imaps");
            store.connect(endpoint.getHost(), endpoint.getPort(),
                    credential.getUsername(), credential.getSecret());
            ((ManagedConnection) connection).setNativeHandle(store);
            return AuthResult.success("imap-password", "sessionref://mail/" + connection.id(),
                    Instant.now().plusSeconds(1800).toString());
        } catch (MessagingException | ClassCastException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "邮箱认证失败: " + connection.endpoint(), e);
        }
    }

    @Override
    public CapabilityHint describeCapabilities(Connection connection) throws MucpException {
        return new CapabilityHint("mail", id(), manifest().getCapabilityHint());
    }

    @Override
    protected void closeNative(Object handle) {
        if (handle instanceof Store) {
            try {
                ((Store) handle).close();
            } catch (MessagingException ignored) {
                // 幂等关闭
            }
        }
    }
}
