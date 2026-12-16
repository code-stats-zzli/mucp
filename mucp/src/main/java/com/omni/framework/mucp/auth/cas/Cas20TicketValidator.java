package com.omni.framework.mucp.auth.cas;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CAS 2.0/3.0 serviceValidate 校验器（零依赖，JDK HttpURLConnection）。
 *
 * <p>解析 {@code <cas:authenticationSuccess>} 下的 {@code <cas:user>} 与
 * {@code <cas:attributes>}。失败时返回 null，由上层转成标准错误码。</p>
 */
public class Cas20TicketValidator implements TicketValidator {

    private static final Pattern USER = Pattern.compile(
            "<(?:cas:)?user[^>]*>([^<]+)</(?:cas:)?user>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTRIBUTE = Pattern.compile(
            "<(?:cas:)?([a-zA-Z][\\w-]*)[^>]*>([^<]+)</(?:cas:)?\\1>", Pattern.CASE_INSENSITIVE);
    private static final Pattern PGT = Pattern.compile(
            "<(?:cas:)?proxyGrantingTicket[^>]*>([^<]+)</(?:cas:)?proxyGrantingTicket>",
            Pattern.CASE_INSENSITIVE);
    private static final String[] SKIP = {"user", "proxyGrantingTicket", "authenticationSuccess", "attributes"};

    private final String validateUrl;
    private final int timeoutMs;

    public Cas20TicketValidator(String validateUrl) {
        this(validateUrl, 5000);
    }

    public Cas20TicketValidator(String validateUrl, int timeoutMs) {
        this.validateUrl = validateUrl;
        this.timeoutMs = timeoutMs <= 0 ? 5000 : timeoutMs;
    }

    @Override
    public String id() { return "cas20"; }

    @Override
    public CasPrincipal validate(String ticket, String serviceUrl) {
        if (ticket == null || ticket.trim().isEmpty()) {
            return null;
        }
        String url = validateUrl
                + (validateUrl.contains("?") ? "&" : "?")
                + "ticket=" + enc(ticket) + "&service=" + enc(serviceUrl);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            int status = conn.getResponseCode();
            InputStream in = status < 400 ? conn.getInputStream() : conn.getErrorStream();
            String xml = read(in);
            if (!xml.contains("authenticationSuccess")) {
                return null;
            }
            Matcher userM = USER.matcher(xml);
            if (!userM.find()) {
                return null;
            }
            String user = userM.group(1).trim();
            Map<String, String> attrs = new LinkedHashMap<String, String>();
            Matcher attrM = ATTRIBUTE.matcher(xml);
            while (attrM.find()) {
                String key = attrM.group(1);
                if (skip(key)) {
                    continue;
                }
                attrs.put(key, attrM.group(2).trim());
            }
            String pgt = null;
            Matcher pgtM = PGT.matcher(xml);
            if (pgtM.find()) {
                pgt = pgtM.group(1).trim();
            }
            return new CasPrincipal(user, attrs, pgt);
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static boolean skip(String key) {
        for (String s : SKIP) {
            if (s.equalsIgnoreCase(key)) {
                return true;
            }
        }
        return false;
    }

    private static String enc(String value) {
        try {
            return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return value;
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
        while ((n = reader.read(buf)) != -1 && sb.length() < 16384) {
            sb.append(buf, 0, n);
        }
        reader.close();
        return sb.toString();
    }
}
