package com.omni.framework.mucp.auth.strategy;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.login.LoginForm;
import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.login.LoginResponse;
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
 * 默认授权策略：内置"常规网站"的前置、执行、后置与填充，四步都留了覆写点。
 *
 * <pre>
 *   login(url, credential)                 ← 拿授权对象
 *     ├─ preLogin(url, credential)         前置处理：组装真实登录请求（默认：表单 POST）
 *     ├─ submit(form)                      执行请求（默认：HttpURLConnection）
 *     └─ postLogin(form, response)         后置处理：解析 token / cookie（默认：Set-Cookie 优先）
 *   fill(headers, info)                    ← 调用时填充（默认：Cookie 头 / Bearer 头）
 * </pre>
 *
 * <p>用户只覆写要变的那一步：改登录字段覆写 {@link #preLogin}，改提取规则覆写 {@link #postLogin}，
 * 改填充方式覆写 {@link #fill}；也可以直接实现 {@link AuthStrategy} 全自己写。</p>
 */
public abstract class AbstractAuthStrategy implements AuthStrategy {

    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "\"(?:access_token|accessToken|token|id_token)\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern EXPIRES_IN_PATTERN = Pattern.compile(
            "\"?expires_in\"?\\s*[:=]\\s*\"?(\\d+)");

    /** 是否为高风险策略（如明文密码），供审计标记。 */
    public boolean highRisk() {
        return false;
    }

    /** 模板方法：前置组装 → 执行 → 后置解析，差异点全在三个钩子里。 */
    @Override
    public final LoginInfo login(MucpUrl url, Credential credential) throws MucpException {
        LoginForm form = preLogin(url, credential);
        if (form == null) {
            return LoginInfo.none();
        }
        LoginResponse response = submit(form);
        if (!response.isSuccess()) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "登录失败 HTTP " + response.getStatus() + ": " + form.getUrl());
        }
        LoginInfo info = postLogin(form, response);
        return info == null ? LoginInfo.none() : info;
    }

    /**
     * 前置处理：按 url + 凭证组装真实登录请求。默认按常规网站处理——
     * {@code loginUrl}（缺省为首页）上的表单 POST，字段名可由 URL 参数覆盖。
     *
     * @return 登录请求；{@code null} 表示这个方案不需要登录
     */
    protected LoginForm preLogin(MucpUrl url, Credential credential) {
        if (credential == null || credential.getUsername() == null) {
            return null;
        }
        String usernameField = url.param("web.usernameField", "username");
        String passwordField = url.param("web.passwordField", "password");
        String body = encode(usernameField) + "=" + encode(credential.getUsername())
                + "&" + encode(passwordField) + "=" + encode(credential.getSecret());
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
            http.setConnectTimeout(5000);
            http.setReadTimeout(5000);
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
     * 后置处理：从响应里解析授权对象。默认规则——
     * 有 Set-Cookie 就按 Cookie 会话处理，否则从响应体取 token；同时解析有效期。
     */
    protected LoginInfo postLogin(LoginForm form, LoginResponse response) {
        long expiresAt = expiryOf(response);
        String cookie = joinCookies(response.getCookies());
        if (cookie != null) {
            return LoginInfo.of(AuthScheme.COOKIE, cookie,
                    "sessionref://cookie/" + host(form.getUrl()), expiresAt);
        }
        String token = extractToken(response.getBody());
        if (token != null) {
            return LoginInfo.of(AuthScheme.BEARER, token,
                    "tokenref://header/" + host(form.getUrl()), expiresAt);
        }
        return LoginInfo.none();
    }

    /**
     * 解析有效期：优先响应体的 {@code expires_in}（秒），否则取 Set-Cookie 的
     * {@code Max-Age} / {@code Expires} 里最早的时间。都拿不到就当不失效。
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

    /**
     * 填充：默认规则——Cookie 会话写 {@code Cookie} 头（会话容器已经写了就不重复写），
     * Basic 写现成的 {@code Authorization} 值，其余按 Bearer 写 {@code Authorization} 头。
     */
    @Override
    public void fill(Map<String, String> headers, LoginInfo info) {
        if (headers == null || info == null || !info.hasValue()) {
            return;
        }
        if (info.isCookie()) {
            if (!headers.containsKey("Cookie")) {
                headers.put("Cookie", info.getValue());
            }
        } else if (info.isBasic()) {
            headers.put("Authorization", info.getValue());
        } else {
            headers.put("Authorization", "Bearer " + info.getValue());
        }
    }

    /** 登录地址：URL 参数 loginUrl 优先，否则退回站点首页。 */
    protected static String loginUrl(MucpUrl url) {
        String configured = url.param("loginUrl");
        if (configured != null && !configured.trim().isEmpty()) {
            return configured.trim();
        }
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

    private static String host(String url) {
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

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return "";
        }
    }
}
