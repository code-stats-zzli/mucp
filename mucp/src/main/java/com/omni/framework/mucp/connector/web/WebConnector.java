package com.omni.framework.mucp.connector.web;

import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Web 连接器：统一能力层。负责首页探测与 fetchPage 能力执行。
 *
 * <p>认证信息填充分两条明确通道，互不重叠：
 * <ul>
 *   <li>会话 Cookie：来自本连接 {@link WebSession} 的容器，由连接器生成 {@code Cookie} 头；</li>
 *   <li>token / Basic：由策略 {@link AuthStrategy#fill} 写 {@code Authorization} 头。</li>
 * </ul>
 * 连接器不再自己判断"cookie 还是 bearer"——那是策略的事，连接器只负责把两条通道合进请求。</p>
 *
 * <p>授权闭环：请求前发现已过期就主动续期；服务端返回 401/403 时续期并重试一次。
 * 续期只更新会话句柄，连接对象不变。</p>
 */
public class WebConnector extends AbstractConnector {

    private static final Logger LOG = LoggerFactory.getLogger(WebConnector.class);

    public WebConnector() {
        super("web-connector");
    }

    @Override
    public String id() {
        return "web-connector";
    }

    @Override
    public ProbeVerdict probe(EndpointFacts facts) throws MucpException {
        if (mock()) {
            return verdict("web", "https", "HTTP/1.1 200 OK (mock)",
                    AbstractConnector.SELF_CONFIDENCE);
        }
        HttpURLConnection connection = null;
        try {
            String protocol = protocolOf(facts);
            URL home = new URL(homeUrl(facts));
            connection = (HttpURLConnection) home.openConnection();
            connection.setConnectTimeout(timeoutMs());
            connection.setReadTimeout(timeoutMs());
            connection.setRequestMethod("GET");
            int code = connection.getResponseCode();
            String server = connection.getHeaderField("Server");
            ProbeVerdict result = verdict("web", protocol,
                    "http.status=" + code + (server == null ? "" : " server=" + server), 88);
            result.setHomeUrl(home.toString());
            return result;
        } catch (IOException e) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "Web 探测失败: " + facts.getHost() + ":" + facts.getPort(), e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    @Override
    protected CapabilityInvocation execute(MucpConnection connection, String capability,
                                           Map<String, String> params) throws MucpException {
        MucpUrl url = connection.url();
        if (!"fetchPage".equals(capability)) {
            return super.execute(connection, capability, params);
        }
        String target = params.get("url");
        if (target == null || target.isEmpty()) {
            target = homeUrl(url);
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("url", target);
        if (mock()) {
            data.put("status", 200);
            data.put("contentType", "text/html; charset=UTF-8");
            data.put("bodyPreview", "<html><head><title>MUCP mock page</title></head>"
                    + "<body>Authenticated session active</body></html>");
            data.put("bytes", 2048);
            data.put("mock", true);
            return CapabilityInvocation.ok(capability, data);
        }

        try {
            renewIfExpired(connection);
            Page page = send(connection, target);
            if (page.needsAuth() && renew(connection)) {
                // 服务端不认这份授权：续期一次再试，仍失败就如实返回
                page = send(connection, target);
            }
            data.put("status", page.status);
            data.put("contentType", page.contentType);
            data.put("bodyPreview", page.body);
            data.put("bytes", page.body.length());
            data.put("mock", false);
            return CapabilityInvocation.ok(capability, data);
        } catch (IOException e) {
            return CapabilityInvocation.fail(capability, "抓取页面失败: " + target + " - " + e.getMessage());
        }
    }

    /** 一次真实请求：先按会话容器生成 Cookie 头，再由策略填 token / Basic 头。 */
    private Page send(MucpConnection connection, String target) throws IOException {
        HttpURLConnection request = null;
        try {
            request = (HttpURLConnection) new URL(target).openConnection();
            MucpUrl url = connection.url();
            request.setConnectTimeout(timeoutMs());
            request.setReadTimeout(timeoutMs());
            request.setRequestMethod("GET");
            fill(request, connection, target);
            int status = request.getResponseCode();
            String body = read(status < 400 ? request.getInputStream() : request.getErrorStream());
            return new Page(status, request.getContentType(), body);
        } finally {
            if (request != null) {
                request.disconnect();
            }
        }
    }

    /** 把认证信息写进请求头：Cookie 只从会话容器来，token 只从策略来。 */
    protected void fill(HttpURLConnection request, MucpConnection connection, String target) {
        Map<String, String> headers = new LinkedHashMap<String, String>();

        WebSession session = sessionOf(connection);
        if (session != null) {
            String cookie = session.cookieHeader(target);
            if (cookie != null) {
                headers.put("Cookie", cookie);
            }
        }
        AuthStrategy strategy = connection.authStrategy();
        if (strategy != null) {
            strategy.fill(headers, connection.authInfo());
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            request.setRequestProperty(entry.getKey(), entry.getValue());
        }
    }

    /** 过期就主动续期，避免先打一次注定 401 的请求。 */
    private void renewIfExpired(MucpConnection connection) {
        WebSession session = sessionOf(connection);
        if (session != null && session.needsRenewal()) {
            renew(connection);
        }
    }

    /** 续期一次；失败记录并返回 false，由调用方决定是否继续用旧授权。 */
    private boolean renew(MucpConnection connection) {
        WebSession session = sessionOf(connection);
        if (session == null || session.strategy() == null) {
            return false;
        }
        try {
            LoginInfo renewed = session.renew();
            boolean success = renewed != null && renewed.hasValue();
            LOG.info("auth renewed connector={} endpoint={} success={} expiresAt={}",
                    connection.connectorType(), connection.url().endpoint(), success,
                    renewed == null ? null : renewed.getExpiresAt());
            return success;
        } catch (MucpException e) {
            LOG.warn("auth renew failed connector={} endpoint={} code={}",
                    connection.connectorType(), connection.url().endpoint(), e.getCode());
            return false;
        }
    }

    private static WebSession sessionOf(MucpConnection connection) {
        Object handle = connection.nativeHandle();
        return handle instanceof WebSession ? (WebSession) handle : null;
    }

    private static String homeUrl(MucpUrl url) {
        if (url.getHomeUrl() != null && !url.getHomeUrl().trim().isEmpty()) {
            return url.getHomeUrl();
        }
        String protocol = url.getPort() != null && url.getPort() == 443 ? "https" : "http";
        return protocol + "://" + url.endpoint();
    }

    /** 探测用首页：先用事实里的 homeUrl，没有就按端点拼一个。 */
    private static String homeUrl(EndpointFacts facts) {
        if (facts.getHomeUrl() != null && !facts.getHomeUrl().trim().isEmpty()) {
            return facts.getHomeUrl();
        }
        return protocolOf(facts) + "://" + facts.getHost()
                + (facts.getPort() == null ? "" : ":" + facts.getPort());
    }

    /** 协议来自目录型号（facts 里的生效值）；缺省时才按 443 猜。 */
    private static String protocolOf(EndpointFacts facts) {
        if (facts.getProtocol() != null && !facts.getProtocol().trim().isEmpty()) {
            return facts.getProtocol();
        }
        return facts.getPort() != null && facts.getPort() == 443 ? "https" : "http";
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        StringBuilder body = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        try {
            char[] buf = new char[1024];
            int n;
            while ((n = reader.read(buf)) != -1 && body.length() < 2048) {
                body.append(buf, 0, n);
            }
        } finally {
            reader.close();
        }
        return body.toString();
    }

    @Override
    public CapabilityHint describeCapabilities(Endpoint endpoint) throws MucpException {
        return new CapabilityHint("web", id(), manifest().getCapabilityHint());
    }

    /** 一次页面请求的结果。 */
    private static final class Page {
        private final int status;
        private final String contentType;
        private final String body;

        private Page(int status, String contentType, String body) {
            this.status = status;
            this.contentType = contentType;
            this.body = body == null ? "" : body;
        }

        private boolean needsAuth() {
            return status == HttpURLConnection.HTTP_UNAUTHORIZED
                    || status == HttpURLConnection.HTTP_FORBIDDEN;
        }
    }
}
