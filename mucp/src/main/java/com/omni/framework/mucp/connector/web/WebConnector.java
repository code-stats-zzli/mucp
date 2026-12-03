package com.omni.framework.mucp.connector.web;

import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.AbstractConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Web 连接器：统一能力层。负责首页探测与 fetchPage 能力执行；
 * 连接建立与表单/Cookie 授权由 MucpDriver（如 BuiltinWebDriver）负责。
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
                    AbstractConnector.MOCK_CONFIDENCE);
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
            // 数据面授权注入：从会话态取 token/cookie 组装请求头（不传凭证原文）
            applyAuthorization(conn, config);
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

    /**
     * 从 ConnectorConfig 的会话态注入授权请求头：
     * form-cookie → Cookie；token-header/bearer → Authorization。
     * 值来自会话内托管的安全引用，绝不从入参 params 读取。
     */
    private static void applyAuthorization(HttpURLConnection conn, ConnectorConfig config) {
        String cookie = config.option("cookie");
        String scheme = config.option("authScheme");
        String token = config.option("authToken");
        String tokenRef = config.option("authTokenRef");
        if (cookie != null && !cookie.trim().isEmpty()
                && (scheme == null || "form-cookie".equalsIgnoreCase(scheme))) {
            conn.setRequestProperty("Cookie", cookie);
        }
        String bearer = token != null && !token.trim().isEmpty() ? token : tokenRef;
        if (bearer != null && !bearer.trim().isEmpty()
                && (scheme == null || !"form-cookie".equalsIgnoreCase(scheme))) {
            conn.setRequestProperty("Authorization", "Bearer " + bearer);
        }
    }

    @Override
    public CapabilityHint describeCapabilities(Connection connection) throws MucpException {
        return new CapabilityHint("web", id(), manifest().getCapabilityHint());
    }
}
