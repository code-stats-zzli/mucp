package com.omni.framework.mucp.driver.builtin;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

import java.io.IOException;
import java.io.OutputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** Web 内置驱动：建立 Cookie 会话 + 表单登录，登录成功即授权成功。 */
@MucpDriverBinding(id = "web-driver", connector = "web-connector", defaultDriver = true)
public class BuiltinWebDriver extends AbstractDriver {

    private static final String MOCK_HANDLE = "mock-web-cookie-session";

    @Override
    public String id() {
        return "web-driver";
    }

    @Override
    public String connectorType() {
        return "web-connector";
    }

    /** Web 默认驱动类：JDK 内置 HttpURLConnection，无需外部依赖。 */
    @Override
    protected String defaultDriverClass() {
        return "java.net.HttpURLConnection";
    }

    @Override
    protected Object openNative(Class<?> driverClass, MucpUrl url, Properties props, Credential credential)
            throws MucpException {
        if (isMock(props)) {
            return MOCK_HANDLE;
        }
        CookieManager cookieManager = new CookieManager();
        CookieHandler.setDefault(cookieManager);
        login(url, props, credential);
        return cookieManager;
    }

    private void login(MucpUrl url, Properties props, Credential credential) throws MucpException {
        if (credential == null || credential.getUsername() == null) {
            return;
        }
        HttpURLConnection http = null;
        try {
            String loginUrl = prop(props, "loginUrl", prop(props, "homeUrl", homeUrl(url)));
            String body = encode(prop(props, "web.usernameField", "username")) + "="
                    + encode(credential.getUsername()) + "&"
                    + encode(prop(props, "web.passwordField", "password")) + "="
                    + encode(credential.getSecret());
            http = (HttpURLConnection) new URL(loginUrl).openConnection();
            http.setConnectTimeout(timeout(props));
            http.setReadTimeout(timeout(props));
            http.setRequestMethod("POST");
            http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            OutputStream out = http.getOutputStream();
            try {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            int code = http.getResponseCode();
            if (code >= 400) {
                throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                        "Web 登录返回 HTTP " + code + ": " + loginUrl);
            }
        } catch (IOException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "Web 认证失败: " + url.getHost() + ":" + url.getPort(), e);
        } finally {
            if (http != null) {
                http.disconnect();
            }
        }
    }

    @Override
    protected AuthResult authorize(Object nativeHandle, Credential credential, MucpUrl url) {
        String ref = MOCK_HANDLE.equals(nativeHandle)
                ? "tokenref://web/" + url.getHost()
                : "sessionref://web/" + url.getHost() + ":" + url.getPort();
        return AuthResult.success("form-cookie", ref);
    }

    @Override
    protected void closeNative(Object nativeHandle) {
        // Cookie 会话由 CookieManager 过期策略管理，无需显式释放
    }

    private static String homeUrl(MucpUrl url) {
        String protocol = url.getPort() != null && url.getPort() == 443 ? "https" : "http";
        return protocol + "://" + url.getHost()
                + (url.getPort() == null ? "" : ":" + url.getPort());
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (java.io.IOException e) {
            return "";
        }
    }
}
