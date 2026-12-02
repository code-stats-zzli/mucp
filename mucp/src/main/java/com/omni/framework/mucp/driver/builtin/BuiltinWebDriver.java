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

import java.io.OutputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/** Web 内置驱动：建立 Cookie 会话 + 表单登录授权。 */
public class BuiltinWebDriver extends AbstractDriver {

    @Override
    public String id() {
        return "web-driver";
    }

    @Override
    public String connectorType() {
        return "web-connector";
    }

    @Override
    public String version() {
        return "1.0.0";
    }

    @Override
    public List<String> systemTypes() {
        return com.omni.framework.mucp.probe.SystemTypeFamily.systemTypesOf(
                com.omni.framework.mucp.probe.SystemTypeFamily.WEB);
    }

    @Override
    public List<String> protocols() {
        return Arrays.asList("http", "https");
    }

    /** Web 默认驱动类：JDK 内置 HttpURLConnection，无需外部依赖。 */
    @Override
    protected String defaultDriverClass() {
        return "java.net.HttpURLConnection";
    }

    @Override
    protected Connection openConnection(Class<?> driverClass, Endpoint endpoint, ConnectorConfig config)
            throws MucpException {
        if (config.isMock()) {
            return new ManagedConnection(connectorType(), endpoint, "mock-web-cookie-session");
        }
        CookieManager cookieManager = new CookieManager();
        CookieHandler.setDefault(cookieManager);
        return new ManagedConnection(connectorType(), endpoint, cookieManager);
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return AuthResult.success("form-cookie", "tokenref://web/" + connection.id(),
                    Instant.now().plusSeconds(3600).toString());
        }
        HttpURLConnection http = null;
        try {
            Endpoint endpoint = connection.endpoint();
            String protocol = endpoint.getPort() == 443 ? "https" : "http";
            String loginUrl = config.option("loginUrl", config.option("homeUrl",
                    protocol + "://" + endpoint));
            String body = encode(config.option("web.usernameField", "username")) + "=" + encode(credential.getUsername())
                    + "&" + encode(config.option("web.passwordField", "password")) + "=" + encode(credential.getSecret());
            http = (HttpURLConnection) new URL(loginUrl).openConnection();
            http.setConnectTimeout(config.getTimeoutMs());
            http.setReadTimeout(config.getTimeoutMs());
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
                return AuthResult.failure("Web 登录返回 HTTP " + code);
            }
            return AuthResult.success("form-cookie", "sessionref://web/" + connection.id(),
                    Instant.now().plusSeconds(1800).toString());
        } catch (java.io.IOException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "Web 认证失败: " + connection.endpoint(), e);
        } finally {
            if (http != null) {
                http.disconnect();
            }
        }
    }

    @Override
    protected void closeNative(Object handle) {
        // Cookie 会话由 CookieManager 过期策略管理，无需显式释放
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (java.io.IOException e) {
            return "";
        }
    }
}
