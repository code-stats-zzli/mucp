package com.omni.framework.mucp.sample.web;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 演示页自用的"授权靶场"：同一应用内提供各策略的真实 HTTP 端点，
 * 让 basic / token-header / api-key / form-cookie / oauth2-demo 都能真实认证成功，
 * 不需要外网的登录站点，也不产生明文密码回显。
 *
 * <p>这些端点只给演示页用，不是 MUCP 协议的一部分；页面把它们当普通 Web 站点，
 * 走的是同一套 RESOLVE → AUTH → SESSION → HANDOFF → invoke 骨架。</p>
 */
@RestController
public class DemoAuthSiteController {

    public static final String USER = "demo";
    public static final String PASSWORD = "mucp-demo";
    public static final String TOKEN = "demo-access-token";
    public static final String API_KEY = "demo-api-key";
    public static final String COOKIE = "MUCPDEMO=demo-session";

    /** Basic：校验 Authorization: Basic base64(demo:mucp-demo)。 */
    @GetMapping("/demo-site/basic")
    public ResponseEntity<Map<String, Object>> basic(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!expectedBasic().equals(authorization)) {
            return ResponseEntity.status(401).body(error("Basic 校验失败，需要 demo/mucp-demo"));
        }
        return ResponseEntity.ok(page("basic", "Basic 认证通过"));
    }

    /** Token 交换：表单登录换 access_token（供 token-header 策略）。 */
    @PostMapping("/demo-site/token")
    public ResponseEntity<Map<String, Object>> token(
            @RequestParam(required = false) String username,
            @RequestParam(required = false) String password) {
        if (!USER.equals(username) || !PASSWORD.equals(password)) {
            return ResponseEntity.status(401).body(error("token 交换失败，需要 demo/mucp-demo"));
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("access_token", TOKEN);
        body.put("token_type", "Bearer");
        body.put("expires_in", 3600);
        return ResponseEntity.ok(body);
    }

    /** form-cookie：表单登录返回 Set-Cookie，后续请求带 Cookie。 */
    @PostMapping("/demo-site/login")
    public ResponseEntity<Map<String, Object>> login(
            @RequestParam(required = false) String username,
            @RequestParam(required = false) String password) {
        if (!USER.equals(username) || !PASSWORD.equals(password)) {
            return ResponseEntity.status(401).body(error("表单登录失败，需要 demo/mucp-demo"));
        }
        return ResponseEntity.ok()
                .header("Set-Cookie", COOKIE + "; Path=/; HttpOnly")
                .body(page("form-cookie", "表单登录通过，Cookie 已下发"));
    }

    /** API Key：校验 X-Api-Key。 */
    @GetMapping("/demo-site/api-key")
    public ResponseEntity<Map<String, Object>> apiKey(
            @RequestHeader(value = "X-Api-Key", required = false) String key) {
        if (!API_KEY.equals(key)) {
            return ResponseEntity.status(401).body(error("API Key 校验失败，需要 " + API_KEY));
        }
        return ResponseEntity.ok(page("api-key", "API Key 认证通过"));
    }

    /** OAuth2 风格：grant_type=password 换 token（供 oauth2-demo 策略）。 */
    @PostMapping(value = "/demo-site/oauth2/token",
            consumes = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_FORM_URLENCODED_VALUE})
    public ResponseEntity<Map<String, Object>> oauth2(@RequestBody(required = false) String body,
                                                       @RequestParam(required = false) String grant_type,
                                                       @RequestParam(required = false) String username,
                                                       @RequestParam(required = false) String password) {
        Map<String, String> fields = fields(body);
        String grant = first(fields.get("grant_type"), grant_type);
        String user = first(fields.get("username"), username);
        String pass = first(fields.get("password"), password);
        if (!"password".equals(grant) || !USER.equals(user) || !PASSWORD.equals(pass)) {
            return ResponseEntity.status(401).body(error("OAuth2 换 token 失败，需要 password 授权 + demo/mucp-demo"));
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("access_token", "demo-oauth2-token");
        result.put("token_type", "Bearer");
        result.put("expires_in", 3600);
        return ResponseEntity.ok(result);
    }

    /** JSON 与表单两种登录体统一拆成字段，演示端点不关心客户端用哪种。 */
    private static Map<String, String> fields(String body) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        if (!StringUtils.hasText(body)) { return out; }
        String trimmed = body.trim();
        if (trimmed.startsWith("{")) {
            for (String pair : trimmed.replace("{", "").replace("}", "").split(",")) {
                int colon = pair.indexOf(':');
                if (colon < 0) { continue; }
                String key = unquote(pair.substring(0, colon));
                String value = unquote(pair.substring(colon + 1));
                out.put(key, value);
            }
        } else {
            for (String pair : trimmed.split("&")) {
                int eq = pair.indexOf('=');
                if (eq < 0) { continue; }
                try {
                    out.put(URLDecoder.decode(pair.substring(0, eq), "UTF-8"),
                            URLDecoder.decode(pair.substring(eq + 1), "UTF-8"));
                } catch (Exception ignored) { /* 非法编码直接跳过 */ }
            }
        }
        return out;
    }

    private static String unquote(String value) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String first(String a, String b) {
        return StringUtils.hasText(a) ? a : b;
    }

    /** 抓取页：携带 Bearer / Cookie / Basic 任一即可，能力调用的目标。 */
    @GetMapping("/demo-site/profile")
    public ResponseEntity<Map<String, Object>> profile(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "Cookie", required = false) String cookie) {
        boolean bearer = TOKEN.equals(stripBearer(authorization))
                || "demo-oauth2-token".equals(stripBearer(authorization));
        boolean basic = expectedBasic().equals(authorization);
        boolean formCookie = cookie != null && cookie.contains("MUCPDEMO=demo-session");
        if (!(bearer || basic || formCookie)) {
            return ResponseEntity.status(401).body(error("需要 Bearer / Basic / Cookie 任一授权态"));
        }
        return ResponseEntity.ok(page("profile", "已认证会话读取到用户资料"));
    }

    /** 无需认证的公共页面：给指纹探测与 fetchPage 的缺省目标。 */
    @GetMapping("/demo-site/home")
    public Map<String, Object> home() {
        return page("home", "MUCP 演示站点首页");
    }

    private static String stripBearer(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return null;
        }
        return authorization.substring(7);
    }

    private static String expectedBasic() {
        String plain = USER + ":" + PASSWORD;
        return "Basic " + Base64.getEncoder().encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, Object> page(String kind, String message) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("site", "demo-site");
        body.put("page", kind);
        body.put("message", message);
        body.put("authenticated", true);
        return body;
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("authenticated", false);
        body.put("error", message);
        return body;
    }
}
