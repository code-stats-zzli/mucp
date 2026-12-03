package com.omni.framework.mucp.driver.builtin;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;

import java.util.Properties;

/** 邮件内置驱动：IMAP/IMAPS 会话建立，Store 连上即授权成功。 */
@MucpDriverBinding(id = "mail-driver", connector = "mail-connector", defaultDriver = true)
public class BuiltinMailDriver extends AbstractDriver {

    @Override
    public String id() {
        return "mail-driver";
    }

    @Override
    public String connectorType() {
        return "mail-connector";
    }

    /** 邮件默认驱动类：Jakarta Mail Session。 */
    @Override
    protected String defaultDriverClass() {
        return "jakarta.mail.Session";
    }

    @Override
    protected MucpConnector openConnection(Class<?> driverClass, MucpUrl url, Credential credential)
            throws MucpException {
        if (url.isMock()) {
            return complete("mock-imap-store", credential, url);
        }
        Properties mailProps = new Properties();
        mailProps.put("mail.imaps.ssl.enable", prop(url, "mail.ssl", "true"));
        mailProps.put("mail.imaps.timeout", String.valueOf(url.timeoutMs()));
        mailProps.put("mail.imap.timeout", String.valueOf(url.timeoutMs()));
        try {
            jakarta.mail.Session mailSession = jakarta.mail.Session.getInstance(mailProps);
            Store store = mailSession.getStore("imaps");
            store.connect(url.getHost(), url.getPort(),
                    credential == null ? null : credential.getUsername(),
                    credential == null ? null : credential.getSecret());
            return complete(store, credential, url);
        } catch (MessagingException | ClassCastException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "邮箱连接失败: " + url.getHost() + ":" + url.getPort(), e);
        }
    }

    @Override
    protected void authorize(MucpConnector connection, Credential credential, MucpUrl url) {
        connection.authorized("imap-password",
                "sessionref://mail/" + url.getHost() + ":" + url.getPort(), null);
    }

    @Override
    protected void closeNative(Object nativeHandle) {
        if (nativeHandle instanceof Store) {
            try {
                ((Store) nativeHandle).close();
            } catch (MessagingException ignored) {
                // 幂等关闭
            }
        }
    }
}
