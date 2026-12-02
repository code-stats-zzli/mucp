package com.omni.framework.mucp.driver.builtin;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.Endpoint;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/** 邮件内置驱动：IMAP/IMAPS 会话建立与授权。 */
public class BuiltinMailDriver extends AbstractDriver {

    @Override
    public String id() {
        return "mail-driver";
    }

    @Override
    public String connectorType() {
        return "mail-connector";
    }

    @Override
    public String version() {
        return "1.0.0";
    }

    @Override
    public List<String> systemTypes() {
        return Arrays.asList("mail", "163", "qq-mail", "exchange");
    }

    @Override
    public List<String> protocols() {
        return Arrays.asList("imap", "imaps", "smtp", "pop3");
    }

    @Override
    public Connection connect(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return new ManagedConnection(connectorType(), endpoint, "mock-imap-store");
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
        return new ManagedConnection(connectorType(), endpoint, Session.getInstance(properties));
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
