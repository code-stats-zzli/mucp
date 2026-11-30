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
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.probe.PortFingerprint;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Store;

import java.io.IOException;
import java.net.Socket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    public CapabilityInvocation invoke(Connection connection, String capability,
                                       Map<String, String> params, ConnectorConfig config) throws MucpException {
        if (!"listMessages".equals(capability)) {
            return super.invoke(connection, capability, params, config);
        }
        String folderName = params.get("folder");
        if (folderName == null || folderName.isEmpty()) {
            folderName = "INBOX";
        }
        int limit = 5;
        try {
            if (params.get("limit") != null) {
                limit = Integer.parseInt(params.get("limit"));
            }
        } catch (NumberFormatException ignored) {
            // 非法 limit 使用默认值
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("folder", folderName);
        if (config.isMock()) {
            List<Map<String, Object>> messages = new ArrayList<Map<String, Object>>();
            for (int i = 1; i <= 3; i++) {
                Map<String, Object> mail = new LinkedHashMap<String, Object>();
                mail.put("from", "sender" + i + "@example.com");
                mail.put("subject", "MUCP mock message " + i);
                mail.put("date", "2026-11-30T09:00:0" + i + "Z");
                messages.add(mail);
            }
            data.put("messages", messages);
            data.put("count", messages.size());
            data.put("mock", true);
            return CapabilityInvocation.ok(capability, data);
        }
        Store store = (Store) connection.nativeHandle();
        if (store == null || !store.isConnected()) {
            return CapabilityInvocation.fail(capability, "邮箱会话未建立或已断开");
        }
        Folder folder = null;
        try {
            folder = store.getFolder(folderName);
            folder.open(Folder.READ_ONLY);
            Message[] all = folder.getMessages();
            int from = Math.max(1, all.length - limit + 1);
            List<Map<String, Object>> messages = new ArrayList<Map<String, Object>>();
            for (int i = from; i <= all.length; i++) {
                Map<String, Object> mail = new LinkedHashMap<String, Object>();
                mail.put("from", all[i - 1].getFrom().length > 0
                        ? all[i - 1].getFrom()[0].toString() : "<unknown>");
                mail.put("subject", all[i - 1].getSubject());
                mail.put("date", String.valueOf(all[i - 1].getSentDate()));
                messages.add(mail);
            }
            data.put("messages", messages);
            data.put("count", messages.size());
            data.put("mock", false);
            return CapabilityInvocation.ok(capability, data);
        } catch (MessagingException e) {
            return CapabilityInvocation.fail(capability, "读取邮件失败: " + e.getMessage());
        } finally {
            if (folder != null && folder.isOpen()) {
                try {
                    folder.close(false);
                } catch (MessagingException ignored) {
                    // 幂等关闭
                }
            }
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
