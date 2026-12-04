package com.omni.framework.mucp.connector.mail;

import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.connector.support.AbstractConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.url.MucpUrl;
import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Message;
import jakarta.mail.Store;

import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 邮件连接器：统一能力层，提供 listMessages 能力；连接与授权由 MucpDriver 负责。 */
public class MailConnector extends AbstractConnector {

    public MailConnector() {
        super("mail-connector");
    }

    @Override
    public String id() {
        return "mail-connector";
    }

    @Override
    public ProbeVerdict probe(EndpointFacts facts) throws MucpException {
        String system = facts == null || facts.getSystemKey() == null ? "unknown" : facts.getSystemKey();
        String protocol = facts == null || facts.getProtocol() == null ? "imap" : facts.getProtocol();
        if (mock()) {
            return verdict(system, protocol, "IMAP4rev1 MUCP Mock", AbstractConnector.SELF_CONFIDENCE);
        }
        Socket socket = new Socket();
        try {
            socket.connect(new java.net.InetSocketAddress(facts.getHost(), facts.getPort()), timeoutMs());
            return verdict(system, protocol, "IMAP4rev1 (tcp probe)", 85);
        } catch (IOException e) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "邮件端点不可达: " + facts.getHost() + ":" + facts.getPort(), e);
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
                // 幂等关闭
            }
        }
    }

    @Override
    protected CapabilityInvocation execute(MucpConnection connection, String capability,
                                           Map<String, String> params) throws MucpException {
        MucpUrl url = connection.url();
        if (!"listMessages".equals(capability)) {
            return super.execute(connection, capability, params);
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
        if (mock()) {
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
    public CapabilityHint describeCapabilities(Endpoint endpoint) throws MucpException {
        return new CapabilityHint("mail", id(), manifest().getCapabilityHint());
    }
}
