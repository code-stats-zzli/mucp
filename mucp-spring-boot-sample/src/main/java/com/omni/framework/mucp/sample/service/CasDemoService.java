package com.omni.framework.mucp.sample.service;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.auth.AuthAnswer;
import com.omni.framework.mucp.auth.AuthChallenge;
import com.omni.framework.mucp.auth.AuthOutcome;
import com.omni.framework.mucp.auth.FlowOptions;
import com.omni.framework.mucp.auth.Principal;
import com.omni.framework.mucp.auth.SecurityContext;
import com.omni.framework.mucp.auth.AuthEngine;
import com.omni.framework.mucp.auth.cas.CasAuthFlow;
import com.omni.framework.mucp.auth.cas.CasHttp;
import com.omni.framework.mucp.auth.cas.Cas20TicketValidator;
import com.omni.framework.mucp.auth.cas.InMemoryCookieJar;
import com.omni.framework.mucp.auth.cas.RegexFormParser;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * CAS 单点登录演示：在本地用内存版 CAS Server 走完整六步握手。
 *
 * <p>演示账号 demo / mucp-demo，登录后访问受保护的 /app/profile 返回 JSON。
 * 动态字段（execution / lt）每次都变，证明单步表单策略无法覆盖，认证状态机可以。</p>
 *
 * <p>传输层 {@link CasHttp} 用内存假实现：串起同一个 CasAuthFlow 的 GET/POST，
 * 不依赖真实网络，测试与页面都能稳定复现。生产环境换成 {@code JdkCasHttp} 即可真连。</p>
 */
@Service
public class CasDemoService {

    private static final String LOGIN_USER = "demo";
    private static final String LOGIN_PASS = "mucp-demo";

    private final AuthEngine engine;
    private final ConcurrentMap<String, String> tickets = new ConcurrentHashMap<String, String>();

    public CasDemoService() {
        this.engine = new AuthEngine();
        // 内存 CAS Server：本地假传输 + 真校验器逻辑
        CasAuthFlow flow = new CasAuthFlow(
                new RegexFormParser(),
                new Cas20TicketValidator("http://cas.local/serviceValidate") {
                    @Override
                    public com.omni.framework.mucp.auth.cas.CasPrincipal validate(String ticket, String service) {
                        String user = tickets.get(ticket);
                        if (user == null) {
                            return null;
                        }
                        Map<String, String> attrs = new LinkedHashMap<String, String>();
                        attrs.put("displayName", "Demo User");
                        return new com.omni.framework.mucp.auth.cas.CasPrincipal(user, attrs, null);
                    }
                },
                new InMemoryCookieJar(),
                new com.omni.framework.mucp.auth.cas.NoOpBrowserAdapter(),
                new FakeCasHttp(),
                "captcha");
        engine.register(flow);
    }

    /** 场景元数据：演示账号、协议、六步说明，页面从接口读取。 */
    public Map<String, Object> describe() {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("protocol", "CAS 2.0 / service ticket");
        body.put("version", "v2.0.0");
        body.put("mode", "pure-http");
        body.put("browserRequired", false);
        body.put("loginUrl", "http://cas.local/cas/login?service=...");
        body.put("serviceUrl", "http://app.local/app/profile");
        body.put("username", LOGIN_USER);
        body.put("password", LOGIN_PASS);
        body.put("steps", Arrays.asList(
                "1 GET login?service → 登录页 + CAS JSESSIONID",
                "2 解析每次都变的隐藏字段 execution / lt",
                "3 POST 用户名密码 + 动态字段 → 302 ?ticket=ST",
                "4 从 Location 提取一次性 ticket",
                "5 serviceValidate 校验 ticket → 用户身份",
                "6 GET service?ticket → 业务 JSESSIONID → 访问成功"));
        body.put("extensionPoints", Arrays.asList(
                "FormParser（登录页解析）", "TicketValidator（票据校验）",
                "CookieJar（按域隔离）", "BrowserAdapter（JS 兜底，默认不启用）"));
        return body;
    }

    /** 跑一次 CAS 认证：完整的 prepare→challenge→verify 流程。 */
    public Map<String, Object> run(String username, String password, boolean captcha) {
        long started = System.currentTimeMillis();
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("version", "v2.0.0");

        String user = username == null || username.trim().isEmpty() ? LOGIN_USER : username.trim();
        String pass = password == null || password.isEmpty() ? LOGIN_PASS : password;

        String loginUrl = "http://cas.local/cas/login";
        String serviceUrl = "http://app.local/app/profile";
        FlowOptions options = FlowOptions.builder()
                .put("loginUrl", loginUrl)
                .put("serviceUrl", serviceUrl)
                .put("captcha", captcha ? "true" : "false")
                .build();

        MucpUrl url = MucpUrl.builder("cas.local", 80, "/cas/login").create();
        Credential credential = new Credential("vault://cas-demo", Credential.Type.PASSWORD, user, pass);
        Principal principal = Principal.of("cas-demo", credential);

        List<Map<String, Object>> steps = new ArrayList<Map<String, Object>>();

        try {
            AuthEngine.Prepared prepared = engine.prepared("cas", url, principal, options);
            traceStep(steps, "prepare", "生成 attemptId=" + prepared.attemptId() + "，state 一次性参数");

            AuthChallenge challenge = prepared.challenge;
            traceStep(steps, "challenge", challenge.type().name()
                    + (challenge.requiresUser() ? "（需要用户参与）" : "（自动化，无需浏览器）"));

            AuthOutcome outcome = engine.verifyDirect("cas", prepared, user, pass);
            if (outcome.kind() == AuthOutcome.Kind.CHALLENGE_AGAIN) {
                traceStep(steps, "verify", "触发验证码挑战，attempt 挂起待 resume");
                body.put("success", false);
                body.put("challenge", "IMAGE_CAPTCHA");
                body.put("hint", "验证码场景需 resume(attemptId, answer)，本演示默认不触发");
                body.put("trace", steps);
                body.put("elapsedMs", System.currentTimeMillis() - started);
                return body;
            }
            if (!outcome.success()) {
                traceStep(steps, "verify", "失败：" + outcome.errorCode() + " - " + outcome.message());
                body.put("success", false);
                body.put("error", outcome.errorCode() + ": " + outcome.message());
                body.put("trace", steps);
                body.put("elapsedMs", System.currentTimeMillis() - started);
                return body;
            }

            traceStep(steps, "verify", "六步握手完成：ticket 校验通过，收到业务 JSESSIONID");
            SecurityContext ctx = outcome.context();
            traceStep(steps, "SecurityContext", ctx.describe());

            body.put("success", true);
            body.put("data", profileData(ctx));
            body.put("username", ctx.principal().name());
            body.put("contextRef", ctx.contextRef());
            body.put("authScheme", ctx.state().scheme().code());
            body.put("tokenRef", ctx.state().tokenRef());
            body.put("trace", steps);
            return body;
        } catch (MucpException e) {
            body.put("success", false);
            body.put("error", e.getCode() + ": " + e.getMessage());
            body.put("trace", steps);
            body.put("elapsedMs", System.currentTimeMillis() - started);
            return body;
        }
    }

    private Map<String, Object> profileData(SecurityContext ctx) {
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("message", "CAS 单点登录成功，已访问受保护页面");
        data.put("user", ctx.principal().name());
        data.put("displayName", ctx.claims().get("displayName"));
        data.put("page", "GET /app/profile");
        data.put("cookie", "JSESSIONID=******（业务系统会话，已脱敏）");
        return data;
    }

    private static void traceStep(List<Map<String, Object>> steps, String phase, String detail) {
        Map<String, Object> s = new LinkedHashMap<String, Object>();
        s.put("phase", phase);
        s.put("detail", detail);
        steps.add(s);
    }

    /**
     * 内存 CAS Server 传输：GET 登录页返回带动态字段的 HTML；
     * POST 校验账号密码，成功发 302 ticket；GET service 回调返回 JSESSIONID。
     */
    private final class FakeCasHttp implements CasHttp {

        @Override
        public String id() { return "fake-cas-demo"; }

        @Override
        public Response get(String url, String cookieHeader) {
            if (url.contains("serviceValidate")) {
                return new Response(200, "<cas:authenticationSuccess/>", null, null);
            }
            if (url.contains("/app/profile")) {
                return new Response(200, "{\"ok\":true}",
                        null, Arrays.asList("JSESSIONID=" + UUID.randomUUID().toString() + "; Path=/"));
            }
            // 登录页：动态字段每次都不同
            String execution = "e" + uuid();
            String lt = "LT-" + UUID.randomUUID().toString();
            String html = "<form action='/cas/login' method='POST'>"
                    + "<input type='hidden' name='execution' value='" + execution + "'/>"
                    + "<input type='hidden' name='_eventId' value='submit'/>"
                    + "<input type='hidden' name='lt' value='" + lt + "'/>"
                    + "</form>";
            return new Response(200, html, null,
                    Arrays.asList("CASTGC=TGT-" + UUID.randomUUID().toString() + "; Path=/cas"));
        }

        @Override
        public Response post(String url, String body, String cookieHeader) {
            String user = formValue(body, "username");
            String pass = formValue(body, "password");
            if (LOGIN_USER.equals(user) && LOGIN_PASS.equals(pass)) {
                String ticket = "ST-" + UUID.randomUUID().toString();
                tickets.put(ticket, user);
                return new Response(302, "", "http://app.local/app/profile?ticket=" + ticket, null);
            }
            String html = "<form action='/cas/login' method='POST'>"
                    + "<input type='hidden' name='execution' value='e" + System.nanoTime() + "'/>"
                    + "<div class='error'>用户名或密码错误</div></form>";
            return new Response(200, html, null, null);
        }
    }

    private static String formValue(String body, String key) {
        for (String pair : body.split("&")) {
            if (pair.startsWith(key + "=")) {
                return pair.substring(key.length() + 1);
            }
        }
        return null;
    }

    private static String uuid() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
