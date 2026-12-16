package com.omni.framework.mucp.auth.cas;

import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 零依赖 FormParser：用正则提取 {@code <form>} 的 action/method 与所有 hidden input。
 *
 * <p>CAS 服务端渲染的登录页字段都在 HTML 源码里，正则足够覆盖标准场景；
 * 非标准站点可换成 Jsoup 实现或 SPI 覆盖。</p>
 */
public final class RegexFormParser implements FormParser {

    private static final Pattern FORM = Pattern.compile(
            "<form\\b[^>]*?(?:action\\s*=\\s*[\"']([^\"']*)[\"'])?[^>]*?(?:method\\s*=\\s*[\"']([^\"']*)[\"'])?[^>]*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern INPUT = Pattern.compile(
            "<input\\b([^>]*)>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR = Pattern.compile(
            "([a-zA-Z_][\\w-]*)\\s*=\\s*[\"']([^\"']*)[\"']");
    private static final Pattern CAPTCHA_IMAGE = Pattern.compile(
            "<img\\b[^>]*?src\\s*=\\s*[\"']([^\"']*(?:captcha|verify|vcode)[^\"']*)[\"'][^>]*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ERROR_HINT = Pattern.compile(
            "<[^>]*class\\s*=\\s*[\"'][^\"']*(?:error|alert|message|tip)[^\"']*[\"'][^>]*>\\s*([^<]{2,80})\\s*<",
            Pattern.CASE_INSENSITIVE);

    @Override
    public String id() { return "regex"; }

    @Override
    public LoginFields parse(String html, String pageUrl, String captchaHint) {
        if (html == null || html.trim().isEmpty()) {
            return new LoginFields(null, "POST", null, false, null, "登录页为空");
        }

        String action = null;
        String method = "POST";
        Matcher form = FORM.matcher(html);
        if (form.find()) {
            action = form.group(1);
            method = form.group(2) == null ? "POST" : form.group(2);
        }

        Map<String, String> hidden = new LinkedHashMap<String, String>();
        Matcher inputs = INPUT.matcher(html);
        while (inputs.find()) {
            Map<String, String> attrs = attrs(inputs.group(1));
            String type = lower(attrs.get("type"));
            String name = attrs.get("name");
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            if ("hidden".equals(type)) {
                hidden.put(name, attrs.get("value") == null ? "" : attrs.get("value"));
            }
        }

        boolean captcha = false;
        String captchaImg = null;
        Matcher img = CAPTCHA_IMAGE.matcher(html);
        if (img.find()) {
            captcha = true;
            captchaImg = absolute(img.group(1), pageUrl);
        }
        if (captchaHint != null && !captchaHint.trim().isEmpty() && hidden.containsKey(captchaHint)) {
            captcha = true;
        }

        String error = null;
        Matcher err = ERROR_HINT.matcher(html);
        if (err.find()) {
            error = err.group(0).replaceAll("<[^>]+>", "").trim();
        }

        String resolvedAction = absolute(action, pageUrl);
        return new LoginFields(resolvedAction, method, hidden, captcha, captchaImg, error);
    }

    private static Map<String, String> attrs(String fragment) {
        Map<String, String> map = new LinkedHashMap<String, String>();
        Matcher m = ATTR.matcher(fragment);
        while (m.find()) {
            map.put(m.group(1), decode(m.group(2)));
        }
        return map;
    }

    private static String decode(String value) {
        return value.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'");
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase();
    }

    /** 相对 action 补全为绝对地址。 */
    private static String absolute(String ref, String base) {
        if (ref == null || ref.trim().isEmpty()) {
            return base;
        }
        if (ref.startsWith("http://") || ref.startsWith("https://")) {
            return ref;
        }
        try {
            URL u = new URL(base);
            if (ref.startsWith("/")) {
                return u.getProtocol() + "://" + u.getAuthority() + ref;
            }
            String path = u.getPath();
            int slash = path == null ? -1 : path.lastIndexOf('/');
            String parent = slash < 0 ? "/" : path.substring(0, slash + 1);
            return u.getProtocol() + "://" + u.getAuthority() + parent + ref;
        } catch (Exception e) {
            return ref;
        }
    }
}
