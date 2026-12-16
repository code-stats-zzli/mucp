package com.omni.framework.mucp.auth.cas;

import java.net.HttpCookie;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 单实例 CookieJar：按 host 隔离存储，绝不跨域名携带。
 *
 * <p>这就是 CAS 实现里最容易踩的坑——CAS Server 的 JSESSIONID 与业务系统的
 * JSESSIONID 同名，若不分域保存会把 CAS 会话 Cookie 错带到业务系统。</p>
 */
public final class InMemoryCookieJar implements CookieJar {

    private final ConcurrentMap<String, Map<String, HttpCookie>> byHost =
            new ConcurrentHashMap<String, Map<String, HttpCookie>>();

    @Override
    public String id() { return "in-memory"; }

    @Override
    public void store(String url, List<String> setCookies) {
        if (setCookies == null || setCookies.isEmpty()) {
            return;
        }
        String host = host(url);
        Map<String, HttpCookie> jar = byHost.putIfAbsent(host, new ConcurrentHashMap<String, HttpCookie>());
        if (jar == null) {
            jar = byHost.get(host);
        }
        for (String raw : setCookies) {
            try {
                for (HttpCookie cookie : HttpCookie.parse(raw)) {
                    // Max-Age=0 表示删除
                    if (cookie.getMaxAge() == 0) {
                        jar.remove(cookie.getName());
                    } else {
                        jar.put(cookie.getName(), cookie);
                    }
                }
            } catch (IllegalArgumentException ignored) {
                // 非法 Set-Cookie：跳过，不影响其他条目
            }
        }
    }

    @Override
    public String cookieHeader(String url) {
        Map<String, HttpCookie> jar = byHost.get(host(url));
        if (jar == null || jar.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (HttpCookie cookie : jar.values()) {
            if (cookie.hasExpired()) {
                jar.remove(cookie.getName(), cookie);
                continue;
            }
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(cookie.getName()).append('=').append(cookie.getValue());
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    @Override
    public Map<String, Map<String, String>> snapshot() {
        Map<String, Map<String, String>> snap = new LinkedHashMap<String, Map<String, String>>();
        for (Map.Entry<String, Map<String, HttpCookie>> host : byHost.entrySet()) {
            Map<String, String> cookies = new LinkedHashMap<String, String>();
            for (Map.Entry<String, HttpCookie> e : host.getValue().entrySet()) {
                cookies.put(e.getKey(), e.getValue().getValue());
            }
            snap.put(host.getKey(), cookies);
        }
        return snap;
    }

    @Override
    public void restore(Map<String, Map<String, String>> snapshot) {
        clear();
        if (snapshot == null) {
            return;
        }
        for (Map.Entry<String, Map<String, String>> host : snapshot.entrySet()) {
            Map<String, HttpCookie> jar = new ConcurrentHashMap<String, HttpCookie>();
            for (Map.Entry<String, String> e : host.getValue().entrySet()) {
                jar.put(e.getKey(), new HttpCookie(e.getKey(), e.getValue()));
            }
            byHost.put(host.getKey(), jar);
        }
    }

    @Override
    public void clear() {
        byHost.clear();
    }

    private static String host(String url) {
        try {
            URL u = new URL(url);
            int port = u.getPort();
            return u.getHost() + (port > 0 ? ":" + port : "");
        } catch (Exception e) {
            return url;
        }
    }
}
