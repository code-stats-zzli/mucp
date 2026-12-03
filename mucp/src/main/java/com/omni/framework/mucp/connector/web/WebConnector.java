package com.omni.framework.mucp.connector.web;

import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.connector.support.AbstractConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.url.MucpUrl;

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
    public SystemDescriptor probe(MucpUrl url) throws MucpException {
        if (url.isMock()) {
            return mockDescriptor("web", "https", "HTTP/1.1 200 OK (mock)",
                    AbstractConnector.MOCK_CONFIDENCE);
        }
        HttpURLConnection connection = null;
        try {
            String protocol = url.getPort() != null && url.getPort() == 443 ? "https" : "http";
            URL home = new URL(url.getHomeUrl() != null ? url.getHomeUrl() : protocol + "://" + url.endpoint());
            connection = (HttpURLConnection) home.openConnection();
            connection.setConnectTimeout(url.timeoutMs());
            connection.setReadTimeout(url.timeoutMs());
            connection.setRequestMethod("GET");
            int code = connection.getResponseCode();
            String banner = "HTTP " + code + " server=" + connection.getHeaderField("Server");
            SystemDescriptor descriptor = mockDescriptor("web", protocol, banner, 88);
            descriptor.setHomeUrl(home.toString());
            return descriptor;
        } catch (IOException e) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "Web 探测失败: " + url.endpoint(), e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    @Override
    public CapabilityInvocation invoke(MucpConnector connection, String capability,
                                       Map<String, String> params) throws MucpException {
        MucpUrl url = connection.url();
        if (!"fetchPage".equals(capability)) {
            return super.invoke(connection, capability, params);
        }
        String protocol = url.getPort() != null && url.getPort() == 443 ? "https" : "http";
        String target = params.get("url");
        if (target == null || target.isEmpty()) {
            target = url.getHomeUrl() != null ? url.getHomeUrl() : protocol + "://" + url.endpoint();
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("url", target);
        if (url.isMock()) {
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
            conn = (HttpURLConnection) new URL(target).openConnection();
            conn.setConnectTimeout(url.timeoutMs());
            conn.setReadTimeout(url.timeoutMs());
            conn.setRequestMethod("GET");
            fill(conn, connection);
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
            return CapabilityInvocation.fail(capability, "抓取页面失败: " + target + " - " + e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * 调用流程填充：按建连时的策略，把授权对象写进真实请求。
     *
     * <p>这里不写死 Cookie / Bearer 规则——那是策略的方法。自定义头、签名参数的站点
     * 覆写自己的策略 {@code fill} 即可，连接器一行都不用改。</p>
     */
    protected void fill(HttpURLConnection request, MucpConnector connection) {
        AuthStrategy strategy = connection.authStrategy();
        if (strategy == null) {
            return;
        }
        Map<String, String> headers = new LinkedHashMap<String, String>();
        strategy.fill(headers, connection.authInfo());
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            request.setRequestProperty(entry.getKey(), entry.getValue());
        }
    }

    @Override
    public CapabilityHint describeCapabilities(Endpoint endpoint) throws MucpException {
        return new CapabilityHint("web", id(), manifest().getCapabilityHint());
    }
}
