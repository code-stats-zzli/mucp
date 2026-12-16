package com.omni.framework.mucp.auth.cas;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 默认 CAS 传输：JDK HttpURLConnection，不跟随 302（由 CasAuthFlow 自己处理拿 ticket）。
 */
public final class JdkCasHttp implements CasHttp {

    private final int timeoutMs;

    public JdkCasHttp() { this(5000); }

    public JdkCasHttp(int timeoutMs) {
        this.timeoutMs = timeoutMs <= 0 ? 5000 : timeoutMs;
    }

    @Override
    public String id() { return "jdk"; }

    @Override
    public Response get(String url, String cookieHeader) {
        return request(url, "GET", null, cookieHeader);
    }

    @Override
    public Response post(String url, String body, String cookieHeader) {
        return request(url, "POST", body, cookieHeader);
    }

    private Response request(String url, String method, String body, String cookieHeader) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setInstanceFollowRedirects(false); // 关键：自己处理 302 拿 ticket
            if (cookieHeader != null && !cookieHeader.isEmpty()) {
                conn.setRequestProperty("Cookie", cookieHeader);
            }
            if ("POST".equals(method)) {
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                conn.setDoOutput(true);
                OutputStream out = conn.getOutputStream();
                try {
                    out.write((body == null ? "" : body).getBytes(StandardCharsets.UTF_8));
                } finally {
                    out.close();
                }
            }
            int status = conn.getResponseCode();
            InputStream in = status < 400 ? conn.getInputStream() : conn.getErrorStream();
            String responseBody = read(in);
            String location = conn.getHeaderField("Location");
            List<String> cookies = new ArrayList<String>();
            for (String key : conn.getHeaderFields().keySet()) {
                if ("Set-Cookie".equalsIgnoreCase(key)) {
                    cookies.addAll(conn.getHeaderFields().get(key));
                }
            }
            return new Response(status, responseBody, location, cookies);
        } catch (Exception e) {
            return new Response(0, "", null, null);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        char[] buf = new char[1024];
        int n;
        while ((n = reader.read(buf)) != -1 && sb.length() < 65536) {
            sb.append(buf, 0, n);
        }
        reader.close();
        return sb.toString();
    }
}
