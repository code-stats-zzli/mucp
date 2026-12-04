package com.omni.framework.mucp.connector.web;

import com.omni.framework.mucp.auth.AuthRequest;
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
 * Web 连接器：首页探测与 fetchPage 能力执行。
 *
 * <p>本类只回答两个问题：请求长什么样（{@link #request}），以及怎么把一次请求发出去
 * （{@link #execute}）。授权填充、过期预续期、401 续期重试与审计回填都由
 * {@link AbstractConnector} 的固定模板完成——这里没有一行 token / Cookie 方案判断。</p>
 *
 * <p>会话 Cookie 从本连接的容器按目标地址生成，其余携带方式由连接的授权上下文写入
 * {@link AuthRequest}。新增签名、query token 或多头授权都不需要改本类。</p>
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

    /**
     * 描述请求骨架：method / target / 会话 Cookie。
     * 授权值不在这里写——骨架随后调用 carryAuth 统一落位。
     */
    @Override
    protected AuthRequest request(MucpConnection connection, String capability,
                                  Map<String, String> params) {
        String target = target(connection, params);
        AuthRequest request = AuthRequest.of("GET", target);
        WebSession session = sessionOf(connection);
        if (session != null) {
            String cookie = session.cookieHeader(target);
            if (cookie != null) {
                request.header("Cookie", cookie);
            }
        }
        return request;
    }

    /** 发一次请求；续期与重试由骨架控制，本方法只负责一次 HTTP 往返。 */
    @Override
    protected CapabilityInvocation execute(MucpConnection connection, String capability,
                                           Map<String, String> params, AuthRequest auth) {
        String target = target(connection, params);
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
            Page page = send(auth);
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

    /** 一次真实 HTTP 往返：只用骨架给的请求描述，不认识授权方案。 */
    private Page send(AuthRequest auth) throws IOException {
        HttpURLConnection request = null;
        try {
            request = (HttpURLConnection) new URL(auth.resolvedTarget()).openConnection();
            request.setConnectTimeout(timeoutMs());
            request.setReadTimeout(timeoutMs());
            request.setRequestMethod(auth.method());
            for (Map.Entry<String, String> header : auth.headers().entrySet()) {
                request.setRequestProperty(header.getKey(), header.getValue());
            }
            int status = request.getResponseCode();
            String body = read(status < 400 ? request.getInputStream() : request.getErrorStream());
            return new Page(status, request.getContentType(), body);
        } finally {
            if (request != null) {
                request.disconnect();
            }
        }
    }

    private static WebSession sessionOf(MucpConnection connection) {
        Object handle = connection.nativeHandle();
        return handle instanceof WebSession ? (WebSession) handle : null;
    }

    /** 目标地址：参数优先，缺省用首页。request 与 execute 共用，避免两次解释参数。 */
    private static String target(MucpConnection connection, Map<String, String> params) {
        String target = params.get("url");
        if (target == null || target.isEmpty()) {
            target = homeUrl(connection.url());
        }
        return target;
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
    }
}
