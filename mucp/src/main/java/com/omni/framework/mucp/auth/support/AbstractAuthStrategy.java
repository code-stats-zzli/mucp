package com.omni.framework.mucp.auth.support;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.AuthStrategy;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.handshake.LoginForm;
import com.omni.framework.mucp.auth.handshake.LoginResponse;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 登录模板：内置"常规网站"的前置、执行、后置，三步都留了覆写点。
 *
 * <pre>
 *   login(url, credential)                 ← 拿授权态（final，流程固定）
 *     ├─ preLogin(url, credential)         前置：组装真实登录请求（默认：表单 POST）
 *     ├─ submit(form)                      执行请求（默认：HttpURLConnection）
 *     └─ postLogin(form, response)         后置：解析授权态（默认：Set-Cookie 优先）
 * </pre>
 *
 * <p>填充不在这里：授权态交给 {@link com.omni.framework.mucp.auth.AuthCarrier} 携带
 * （缺省按方案查表，签名类约定由策略自带的携带方式处理）。
 * 因此"改登录字段"只覆写 {@link #preLogin}，"改提取规则"只覆写 {@link #postLogin}，
 * 两者都不需要碰请求头拼装。</p>
 */
public abstract class AbstractAuthStrategy implements AuthStrategy {

    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "\"(?:access_token|accessToken|token|id_token)\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern EXPIRES_IN_PATTERN = Pattern.compile(
            "\"?expires_in\"?\\s*[:=]\\s*\"?(\\d+)");

    /** 模板方法：前置组装 → 执行 → 后置解析，差异点全在三个钩子里。 */
    @Override
    public final AuthState login(MucpUrl url, Credential credential) throws MucpException {
        LoginForm form = preLogin(url, credential);
        if (form == null) {
            return AuthState.none();
        }
        LoginResponse response = submit(form);
        if (!response.isSuccess()) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "登录失败 HTTP " + response.getStatus() + ": " + form.getUrl());
        }
        AuthState state = postLogin(form, response);
        return state == null ? AuthState.none() : state;
    }

    /** 连接超时：默认 5 秒，参数化策略按配置覆写。 */
    protected int connectTimeoutMs() {
        return 5000;
    }

    /** 读超时：默认 5 秒。 */
    protected int readTimeoutMs() {
        return 5000;
    }

    /**
     * 前置：按 url + 凭证组装真实登录请求。默认按常规网站处理——
     * {@code loginUrl}（缺省为首页）上的表单 POST，字段名为 username / password。
     *
     * <p>给了默认实现，子类就只需要覆写真正不同的那一步。</p>
     *
     * @return 登录请求；{@code null} 表示这个方案不需要登录
     */
    protected LoginForm preLogin(MucpUrl url, Credential credential) {
        if (!usable(credential)) {
            return null;
        }
        String body = encode("username") + "=" + encode(credential.getUsername())
                + "&" + encode("password") + "=" + encode(credential.getSecret());
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Accept", "text/html,application/json");
        return LoginForm.form(loginUrl(url), body, headers);
    }

    /** 执行登录请求；默认用 JDK HttpURLConnection，不需要额外依赖。 */
    protected LoginResponse submit(LoginForm form) throws MucpException {
        HttpURLConnection http = null;
        try {
            http = (HttpURLConnection) new URL(form.getUrl()).openConnection();
            http.setRequestMethod(form.getMethod());
            http.setConnectTimeout(connectTimeoutMs());
            http.setReadTimeout(readTimeoutMs());
            if (form.getContentType() != null) {
                http.setRequestProperty("Content-Type", form.getContentType());
            }
            for (Map.Entry<String, String> entry : form.getHeaders().entrySet()) {
                http.setRequestProperty(entry.getKey(), entry.getValue());
            }
            if (form.getBody() != null) {
                http.setDoOutput(true);
                OutputStream out = http.getOutputStream();
                try {
                    out.write(form.getBody().getBytes(StandardCharsets.UTF_8));
                } finally {
                    out.close();
                }
            }
            int status = http.getResponseCode();
            Map<String, String> headers = new LinkedHashMap<String, String>();
            for (Map.Entry<String, List<String>> entry : http.getHeaderFields().entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isEmpty()) {
                    headers.put(entry.getKey(), entry.getValue().get(0));
                }
            }
            List<String> cookies = new ArrayList<String>();
            for (Map.Entry<String, List<String>> entry : http.getHeaderFields().entrySet()) {
                String name = entry.getKey();
                if (name != null && "Set-Cookie".equalsIgnoreCase(name) && entry.getValue() != null) {
                    cookies.addAll(entry.getValue());
                }
            }
            return new LoginResponse(status, read(status < 400 ? http.getInputStream()
                    : http.getErrorStream()), headers, cookies);
        } catch (IOException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "登录请求失败: " + form.getUrl(), e);
        } finally {
            if (http != null) {
                http.disconnect();
            }
        }
    }

    /**
     * 后置：从响应里解析授权态。默认规则——
     * 有 Set-Cookie 就按 Cookie 会话处理，否则从响应体取 token；同时解析有效期。
     *
     * <p>给了默认实现，是因为大多数自定义策略只想改前置（换登录地址/字段），
     * 后置照旧；只覆写需要变的那一步才符合"最小实现负担"。</p>
     */
    protected AuthState postLogin(LoginForm form, LoginResponse response) {
        long expiresAt = expiryOf(response);
        String cookie = joinCookies(response.getCookies());
        if (cookie != null) {
            return AuthState.of(AuthScheme.COOKIE, cookie,
                    "sessionref://cookie/" + host(form.getUrl()), expiresAt);
        }
        String token = extractToken(response.getBody());
        if (token != null) {
            return AuthState.of(AuthScheme.BEARER, token,
                    "tokenref://header/" + host(form.getUrl()), expiresAt);
        }
        return AuthState.none();
    }

    /**
     * 解析有效期：优先响应体的 {@code expires_in}（秒），否则取 Set-Cookie 的
     * {@code Max-Age} 里最早的时间。都拿不到就当不失效。
     */
    protected long expiryOf(LoginResponse response) {
        long now = System.currentTimeMillis();
        Long expiresIn = expiresInSeconds(response.getBody());
        if (expiresIn != null && expiresIn > 0) {
            return now + expiresIn * 1000L;
        }
        long earliest = 0L;
        for (String cookie : response.getCookies()) {
            long expiresAt = cookieExpiry(cookie, now);
            if (expiresAt > now && (earliest == 0L || expiresAt < earliest)) {
                earliest = expiresAt;
            }
        }
        return earliest;
    }

    private static Long expiresInSeconds(String body) {
        if (body == null || body.isEmpty()) {
            return null;
        }
        Matcher matcher = EXPIRES_IN_PATTERN.matcher(body);
        if (matcher.find()) {
            try {
                return Long.parseLong(matcher.group(1));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static long cookieExpiry(String setCookie, long now) {
        if (setCookie == null || setCookie.isEmpty()) {
            return 0L;
        }
        try {
            for (java.net.HttpCookie cookie : java.net.HttpCookie.parse(setCookie)) {
                long maxAge = cookie.getMaxAge();
                if (maxAge > 0) {
                    return now + maxAge * 1000L;
                }
            }
        } catch (IllegalArgumentException ignored) {
            // 非法 Set-Cookie：忽略这一条，不影响其他 cookie
        }
        return 0L;
    }

    /** 登录地址：URL 参数 loginUrl 优先，否则退回站点首页。 */
    protected static String loginUrl(MucpUrl url) {
        String configured = url.param("loginUrl");
        if (configured != null && !configured.trim().isEmpty()) {
            return configured.trim();
        }
        return baseUrl(url);
    }

    /** 站点根地址（从首页推导，缺首页时按端口拼）。 */
    protected static String baseUrl(MucpUrl url) {
        if (url.getHomeUrl() != null && !url.getHomeUrl().trim().isEmpty()) {
            return url.getHomeUrl();
        }
        String protocol = url.getPort() != null && url.getPort() == 443 ? "https" : "http";
        return protocol + "://" + url.getHost() + (url.getPort() == null ? "" : ":" + url.getPort());
    }

    /** Set-Cookie 列表合成一条 Cookie 头（只取 name=value，丢掉属性）。 */
    protected static String joinCookies(List<String> cookies) {
        if (cookies == null || cookies.isEmpty()) {
            return null;
        }
        StringBuilder joined = new StringBuilder();
        for (String cookie : cookies) {
            if (cookie == null) {
                continue;
            }
            int semicolon = cookie.indexOf(';');
            String pair = (semicolon < 0 ? cookie : cookie.substring(0, semicolon)).trim();
            if (pair.isEmpty()) {
                continue;
            }
            if (joined.length() > 0) {
                joined.append("; ");
            }
            joined.append(pair);
        }
        return joined.length() == 0 ? null : joined.toString();
    }

    /** 从响应体里取 token（JSON 字段或 URL 编码参数）。 */
    protected static String extractToken(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        Matcher matcher = TOKEN_PATTERN.matcher(body);
        if (matcher.find()) {
            return matcher.group(1);
        }
        for (String pair : body.split("[&\\n]")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String key = pair.substring(0, eq).trim();
                if ("access_token".equals(key) || "token".equals(key)) {
                    return pair.substring(eq + 1).trim();
                }
            }
        }
        return null;
    }

    protected static String host(String url) {
        try {
            return new URL(url).getHost();
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        StringBuilder body = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        char[] buf = new char[1024];
        int n;
        while ((n = reader.read(buf)) != -1 && body.length() < 4096) {
            body.append(buf, 0, n);
        }
        reader.close();
        return body.toString();
    }

    protected static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return "";
        }
    }

    /** 供子类判断：没有凭证时不发登录请求。 */
    protected static boolean usable(Credential credential) {
        return credential != null && credential.getUsername() != null;
    }

    /** 令牌引用前缀：Cookie 与会话同源，token 与头同源。 */
    protected static String tokenRef(AuthScheme scheme, String loginUrl) {
        String kind = scheme == AuthScheme.COOKIE ? "sessionref://cookie/" : "tokenref://header/";
        return kind + host(loginUrl);
    }
}
