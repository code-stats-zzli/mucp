package com.omni.framework.mucp.driver.builtin;

import com.omni.framework.mucp.auth.AuthMode;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;

import java.util.Properties;

/**
 * 邮件内置驱动：IMAP/IMAPS 会话建立，Store 连上即授权成功。
 *
 * <p>真实模式需要 {@code com.sun.mail:jakarta.mail} 与 {@code com.sun.activation:jakarta.activation}
 * 两个运行时依赖；示例工程已声明。</p>
 */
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

    /** Store.connect 完成口令认证：授权步骤按 EMBEDDED 只登记。 */
    @Override
    protected AuthMode authMode() {
        return AuthMode.EMBEDDED;
    }

    @Override
    protected Object openNative(Class<?> driverClass, MucpUrl url, Credential credential)
            throws MucpException {
        if (runtime().isMock()) {
            return "mock-imap-store";
        }
        Properties mailProps = new Properties();
        mailProps.put("mail.imaps.ssl.enable", prop(url, "mail.ssl", "true"));
        String trust = prop(url, "mail.ssl.trust", null);
        if (trust != null) {
            // 演示 / 自签证书场景：由 URL 参数显式放行，默认仍走 JDK 信任库。
            mailProps.put("mail.imaps.ssl.trust", trust);
            mailProps.put("mail.imap.ssl.trust", trust);
        }
        mailProps.put("mail.imaps.timeout", String.valueOf(runtime().getRequestTimeoutMs()));
        mailProps.put("mail.imap.timeout", String.valueOf(runtime().getRequestTimeoutMs()));
        try {
            jakarta.mail.Session mailSession = jakarta.mail.Session.getInstance(mailProps);
            Store store = mailSession.getStore("imaps");
            store.connect(url.getHost(), url.getPort(),
                    credential == null ? null : credential.getUsername(),
                    credential == null ? null : credential.getSecret());
            return store;
        } catch (MessagingException | ClassCastException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "邮箱连接失败: " + url.getHost() + ":" + url.getPort(), e);
        }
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
