package com.omni.framework.mucp.connector.web;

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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Web 连接器：HTTP/HTTPS 首页探测 + 表单登录 + Cookie 会话托管。
 * 真实模式对有 CSRF/验证码的站点需通过 config.options 定制登录字段。
 */
public class WebConnector extends AbstractConnector {

    public WebConnector() {
        super("web-connector");
    }

    @Override
    public String id() {
        return "web-connector";
    }

    @Override
    public SystemDescriptor probe(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return mockDescriptor("web", "https", "HTTP/1.1 200 OK (mock)",
                    PortFingerprint.confidence(endpoint.getPort()));
        }
        HttpURLConnection connection = null;
        try {
            String protocol = endpoint.getPort() == 443 ? "https" : "http";
            URL url = new URL(config.option("homeUrl", protocol + "://" + endpoint));
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(config.getTimeoutMs());
            connection.setReadTimeout(config.getTimeoutMs());
            connection.setRequestMethod("GET");
            int code = connection.getResponseCode();
            String banner = "HTTP " + code + " server=" + connection.getHeaderField("Server");
            SystemDescriptor descriptor = mockDescriptor("web", protocol, banner, 88);
            descriptor.setHomeUrl(url.toString());
            return descriptor;
        } catch (IOException e) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "Web 探测失败: " + endpoint, e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    @Override
    public Connection connect(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return new ManagedConnection(id(), endpoint, "mock-web-cookie-session");
        }
        CookieManager cookieManager = new CookieManager();
        CookieHandler.setDefault(cookieManager);
        return new ManagedConnection(id(), endpoint, cookieManager);
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return AuthResult.success("form-cookie", "tokenref://web/" + connection.id(),
                    Instant.now().plusSeconds(3600).toString());
        }
        HttpURLConnection connection1 = null;
        try {
            Endpoint endpoint = connection.endpoint();
            String protocol = endpoint.getPort() == 443 ? "https" : "http";
            String loginUrl = config.option("loginUrl", config.option("homeUrl",
                    protocol + "://" + endpoint));
            String userField = config.option("web.usernameField", "username");
            String passField = config.option("web.passwordField", "password");
            String body = encode(userField) + "=" + encode(credential.getUsername())
                    + "&" + encode(passField) + "=" + encode(credential.getSecret());

            connection1 = (HttpURLConnection) new URL(loginUrl).openConnection();
            connection1.setConnectTimeout(config.getTimeoutMs());
            connection1.setReadTimeout(config.getTimeoutMs());
            connection1.setRequestMethod("POST");
            connection1.setDoOutput(true);
            connection1.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            OutputStream out = connection1.getOutputStream();
            try {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            int code = connection1.getResponseCode();
            if (code >= 400) {
                return AuthResult.failure("Web 登录返回 HTTP " + code);
            }
            return AuthResult.success("form-cookie", "sessionref://web/" + connection.id(),
                    Instant.now().plusSeconds(1800).toString());
        } catch (IOException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "Web 认证失败: " + connection.endpoint(), e);
        } finally {
            if (connection1 != null) {
                connection1.disconnect();
            }
        }
    }

    @Override
    public CapabilityInvocation invoke(Connection connection, String capability,
                                       Map<String, String> params, ConnectorConfig config) throws MucpException {
        if (!"fetchPage".equals(capability)) {
            return super.invoke(connection, capability, params, config);
        }
        String protocol = connection.endpoint().getPort() == 443 ? "https" : "http";
        String url = params.get("url");
        if (url == null || url.isEmpty()) {
            url = config.option("homeUrl", protocol + "://" + connection.endpoint());
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("url", url);
        if (config.isMock()) {
            data.put("status", 200);
            data.put("contentType", "text/html; charset=UTF-8");
            data.put("bodyPreview", "<html><head><title>MUCP mock page</title></head>"
                    + "<body>Authenticated session active</body></html>");
            data.put("bytes", 2048);
            data.put("mock", true);
            return CapabilityInvocation.ok(capability, data);
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(config.getTimeoutMs());
            conn.setReadTimeout(config.getTimeoutMs());
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            StringBuilder body = new StringBuilder();
            java.io.InputStream in = code < 400 ? conn.getInputStream() : conn.getErrorStream();
            if (in != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                char[] buf = new char[1024];
                int n;
                while ((n = reader.read(buf)) != -1 && body.length() < 2048) {
                    body.append(buf, 0, n);
                }
                reader.close();
            }
            data.put("status", code);
            data.put("contentType", conn.getContentType());
            data.put("bodyPreview", body.toString());
            data.put("bytes", body.length());
            data.put("mock", false);
            return CapabilityInvocation.ok(capability, data);
        } catch (IOException e) {
            return CapabilityInvocation.fail(capability, "抓取页面失败: " + url + " - " + e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @Override
    public CapabilityHint describeCapabilities(Connection connection) throws MucpException {
        return new CapabilityHint("web", id(), manifest().getCapabilityHint());
    }

    @Override
    protected void closeNative(Object handle) {
        // Cookie 会话由 CookieManager 的过期策略管理，无需显式释放
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (IOException e) {
            return "";
        }
    }
}
