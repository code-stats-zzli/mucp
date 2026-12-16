package com.omni.framework.mucp.auth.cas;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.auth.AuthAnswer;
import com.omni.framework.mucp.auth.AuthAttempt;
import com.omni.framework.mucp.auth.AuthChallenge;
import com.omni.framework.mucp.auth.AuthFlow;
import com.omni.framework.mucp.auth.AuthOutcome;
import com.omni.framework.mucp.auth.ChallengeType;
import com.omni.framework.mucp.auth.FlowOptions;
import com.omni.framework.mucp.auth.PreparedAuth;
import com.omni.framework.mucp.auth.Principal;
import com.omni.framework.mucp.auth.SecurityContext;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * CAS 单点登录认证流（自动化客户端模式，纯 HTTP）。
 *
 * <pre>
 *   GET  login?service → 解析动态表单 → POST 用户名密码 → 捕获 302 ticket
     → serviceValidate 校验 → GET service?ticket 收业务 JSESSIONID → SecurityContext
 * </pre>
 *
 * <p>四个扩展点全部可注入：{@link FormParser} / {@link TicketValidator} /
 * {@link CookieJar} / {@link BrowserAdapter}；HTTP 传输经 {@link CasHttp} 注入，
 * 单测用假实现即可走完整链路，无需真实 CAS Server。</p>
 */
public final class CasAuthFlow implements AuthFlow {

    // attempt.data 的键
    static final String D_LOGIN_URL = "cas.loginUrl";
    static final String D_SERVICE_URL = "cas.serviceUrl";
    static final String D_TICKET = "cas.ticket";
    static final String D_FORM_ACTION = "cas.formAction";
    private static final String DATA_COOKIE_SNAPSHOT = "cas.cookieSnapshot";
    private static final String PREFIX_COOKIE = "cookie:";
    private static final String PREFIX_HIDDEN = "hidden:";

    private final FormParser formParser;
    private final TicketValidator ticketValidator;
    private final CookieJar cookieJar;
    private final BrowserAdapter browser;
    private final CasHttp http;
    private final String captchaField;

    public CasAuthFlow(FormParser formParser, TicketValidator ticketValidator,
                       CookieJar cookieJar, BrowserAdapter browser, CasHttp http,
                       String captchaField) {
        this.formParser = formParser == null ? new RegexFormParser() : formParser;
        this.ticketValidator = ticketValidator;
        this.cookieJar = cookieJar == null ? new InMemoryCookieJar() : cookieJar;
        this.browser = browser == null ? new NoOpBrowserAdapter() : browser;
        this.http = http == null ? new JdkCasHttp() : http;
        this.captchaField = captchaField;
    }

    /** 便捷构造：默认组件，只给校验端点与 service 回调。 */
    public static CasAuthFlow standard(String validateUrl, String loginUrl, String serviceUrl) {
        FlowOptions o = FlowOptions.builder()
                .put("loginUrl", loginUrl).put("serviceUrl", serviceUrl).build();
        return new CasAuthFlow(new RegexFormParser(), new Cas20TicketValidator(validateUrl),
                new InMemoryCookieJar(), new NoOpBrowserAdapter(), new JdkCasHttp(), "captcha");
    }

    @Override
    public String id() { return "cas"; }

    @Override
    public PreparedAuth prepare(MucpUrl url, Principal principal, FlowOptions options) throws MucpException {
        String loginUrl = options == null ? null : options.get("loginUrl");
        String serviceUrl = options == null ? null : options.get("serviceUrl");
        if (loginUrl == null || loginUrl.isEmpty() || serviceUrl == null || serviceUrl.isEmpty()) {
            loginUrl = url == null ? null : url.param("casLoginUrl");
            serviceUrl = url == null ? null : url.param("casServiceUrl");
        }
        if (loginUrl == null || serviceUrl == null) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "CAS 需要 loginUrl 与 serviceUrl（FlowOptions 或 URL 参数）");
        }
        long ttlMs = 300_000L;
        PreparedAuth prepared = PreparedAuth.of(url, principal, null, randomState(), null,
                hostOf(loginUrl), options == null ? null : options.asMap(), ttlMs);
        return prepared;
    }

    @Override
    public AuthChallenge challenge(PreparedAuth prepared) {
        // 自动化客户端模式：凭证由 Principal 持有，无需用户跳转
        return AuthChallenge.none();
    }

    @Override
    public AuthOutcome verify(AuthAttempt attempt, AuthAnswer answer) throws MucpException {
        if (attempt == null) {
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_ATTEMPT_EXPIRED, "attempt 不存在");
        }
        if (attempt.expired()) {
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_ATTEMPT_EXPIRED, "attempt 已过期");
        }
        if (attempt.overLimit()) {
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_ATTEMPT_LIMIT, "验证码尝试次数超限");
        }

        Map<String, String> data = new LinkedHashMap<String, String>(attempt.data());
        String loginUrl = data.get(D_LOGIN_URL);
        String serviceUrl = data.get(D_SERVICE_URL);
        String action;
        Map<String, String> hidden = new LinkedHashMap<String, String>();

        if (data.containsKey(D_FORM_ACTION)) {
            // 恢复态（resume）：验证码失败后重放
            action = data.get(D_FORM_ACTION);
            for (Map.Entry<String, String> e : data.entrySet()) {
                if (e.getKey().startsWith(PREFIX_HIDDEN)) {
                    hidden.put(e.getKey().substring(PREFIX_HIDDEN.length()), e.getValue());
                }
            }
            restoreCookies(data.get(DATA_COOKIE_SNAPSHOT));
        } else {
            // 首次：GET 登录页 → 解析动态字段
            String target = loginUrl + (loginUrl.contains("?") ? "&" : "?")
                    + "service=" + enc(serviceUrl);
            CasHttp.Response page = http.get(target, cookieJar.cookieHeader(target));
            cookieJar.store(target, page.setCookies);
            LoginFields fields = formParser.parse(page.body, target, captchaField);
            if (fields.action() == null) {
                return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_CAS_FORM_PARSE_FAILED,
                        "登录页未找到表单");
            }
            action = fields.action();
            hidden.putAll(fields.hidden());
            data.put(D_FORM_ACTION, action);
            for (Map.Entry<String, String> e : hidden.entrySet()) {
                data.put(PREFIX_HIDDEN + e.getKey(), e.getValue());
            }
            data.put(DATA_COOKIE_SNAPSHOT, snapshotCookies());

            if (fields.captchaPresent() && (answer == null || isBlank(answer.code()))) {
                String mediaRef = fields.captchaImageUrl();
                AuthChallenge challenge = new AuthChallenge(ChallengeType.IMAGE_CAPTCHA,
                        "请输入验证码", null, mediaRef, attempt.attemptId(), attempt.expiresAt(), null);
                return AuthOutcome.challengeAgain(challenge);
            }
        }

        // POST 登录：凭证 + 动态字段（+ 验证码答案）
        Principal principal = attempt.data().containsKey("principal.name")
                ? new Principal(attempt.data().get("principal.name"),
                        attempt.data().get("principal.name"), null, null)
                : null;
        CredentialHolder cred = credentialFrom(attempt, answer);
        if (cred == null || cred.username == null || cred.secret == null) {
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_REQUIRED, "CAS 需要用户名密码凭证");
        }
        StringBuilder body = new StringBuilder();
        body.append(enc("username")).append('=').append(enc(cred.username))
                .append('&').append(enc("password")).append('=').append(enc(cred.secret));
        for (Map.Entry<String, String> e : hidden.entrySet()) {
            body.append('&').append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        if (answer != null && !isBlank(answer.code()) && captchaField != null) {
            body.append('&').append(enc(captchaField)).append('=').append(enc(answer.code()));
        }
        CasHttp.Response login = http.post(action, body.toString(), cookieJar.cookieHeader(action));
        cookieJar.store(action, login.setCookies);

        // 捕获 302 的 ticket
        String ticket = extractTicket(login.location);
        if (ticket == null) {
            LoginFields retry = formParser.parse(login.body, action, captchaField);
            // 只有真正出现验证码才挂起等待补答；纯凭证错误直接失败，
            // 不能伪装成验证码挑战（否则错误密码看起来像"需要验证码"）。
            if (retry.captchaPresent()) {
                AuthChallenge challenge = new AuthChallenge(ChallengeType.IMAGE_CAPTCHA,
                        "请输入验证码", null, retry.captchaImageUrl(), null, attempt.expiresAt(), null);
                return AuthOutcome.challengeAgain(challenge);
            }
            if (retry.hasError()) {
                return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_FAILED,
                        "CAS 登录被拒：" + retry.errorMessage());
            }
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_CAS_TICKET_MISSING,
                    "CAS 登录未返回 ticket（HTTP " + login.status + "）");
        }
        data.put(D_TICKET, ticket);

        // serviceValidate 校验
        String username = ticket;
        Map<String, String> claims = new LinkedHashMap<String, String>();
        if (ticketValidator != null) {
            CasPrincipal cp = ticketValidator.validate(ticket, serviceUrl);
            if (cp == null || !cp.valid()) {
                return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_CAS_VALIDATE_FAILED,
                        "CAS ticket 校验失败");
            }
            username = cp.username();
            claims.putAll(cp.attributes());
        }

        // GET service 回调，收业务系统 JSESSIONID（CAS Server 的 Cookie 不会带过去，域隔离）
        String callback = serviceUrl + (serviceUrl.contains("?") ? "&" : "?") + "ticket=" + enc(ticket);
        CasHttp.Response protectedPage = http.get(callback, cookieJar.cookieHeader(callback));
        cookieJar.store(callback, protectedPage.setCookies);
        String bizCookie = cookieJar.cookieHeader(serviceUrl);

        AuthState state = AuthState.of(AuthScheme.COOKIE, bizCookie,
                "sessionref://cas/" + hostOf(serviceUrl), 0L);
        Principal resolved = principal != null ? principal : Principal.of("cas:" + username, null);
        SecurityContext ctx = new SecurityContext(null, id(), resolved, state, claims, false, 0L);
        return AuthOutcome.authenticated(ctx);
    }

    @Override
    public SecurityContext refresh(SecurityContext expired) throws MucpException {
        // CAS 用 TGT 续期需要额外端点；无 TGT 时明确拒绝，由上层重新走 prepare
        throw new MucpException(MucpErrorCode.MUCP_AUTH_REFRESH_FAILED,
                "CAS 自动化流不支持就地续期，请重新 prepare → verify");
    }

    @Override
    public boolean resumable() { return true; }

    @Override
    public void revoke(SecurityContext context) {
        cookieJar.clear();
    }

    // ===== 内部工具 =====

    /** 从 attempt 或 answer.extras 取凭证（明文只在认证期内存活，不落 attempt 持久化）。 */
    private static CredentialHolder credentialFrom(AuthAttempt attempt, AuthAnswer answer) {
        String user = attempt.data().get("cred.username");
        String secret = attempt.data().get("cred.secret");
        if (answer != null && answer.extras() != null) {
            if (answer.extras().containsKey("username")) {
                user = answer.extras().get("username");
            }
            if (answer.extras().containsKey("password")) {
                secret = answer.extras().get("password");
            }
        }
        return user == null && secret == null ? null : new CredentialHolder(user, secret);
    }

    /** 把凭证放进 attempt.data 供认证期使用（调用方在 prepare 后写入）。 */
    public static Map<String, String> attachCredential(AuthAttempt attempt, String username, String secret) {
        Map<String, String> data = new LinkedHashMap<String, String>(attempt.data());
        data.put("cred.username", username);
        data.put("cred.secret", secret);
        data.put("principal.name", username);
        return data;
    }

    /** 把 loginUrl/serviceUrl 放进 attempt.data。 */
    public static Map<String, String> attachEndpoints(AuthAttempt attempt, String loginUrl, String serviceUrl) {
        Map<String, String> data = new LinkedHashMap<String, String>(attempt.data());
        data.put(D_LOGIN_URL, loginUrl);
        data.put(D_SERVICE_URL, serviceUrl);
        return data;
    }

    private void restoreCookies(String snapshot) {
        if (snapshot == null) {
            return;
        }
        // 简化：快照格式为 "host|name=value;name2=value2" 多行，用换行分隔
        Map<String, Map<String, String>> restored = new LinkedHashMap<String, Map<String, String>>();
        for (String line : snapshot.split("\\n")) {
            int bar = line.indexOf('|');
            if (bar < 0) {
                continue;
            }
            Map<String, String> cookies = new LinkedHashMap<String, String>();
            for (String pair : line.substring(bar + 1).split(";")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                }
            }
            restored.put(line.substring(0, bar), cookies);
        }
        cookieJar.restore(restored);
    }

    private String snapshotCookies() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Map<String, String>> host : cookieJar.snapshot().entrySet()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(host.getKey()).append('|');
            boolean first = true;
            for (Map.Entry<String, String> c : host.getValue().entrySet()) {
                if (!first) {
                    sb.append(';');
                }
                sb.append(c.getKey()).append('=').append(c.getValue());
                first = false;
            }
        }
        return sb.toString();
    }

    public static String extractTicket(String location) {
        if (location == null) {
            return null;
        }
        String[] parts = location.split("[?&]");
        for (String part : parts) {
            if (part.startsWith("ticket=")) {
                String v = part.substring(7);
                int hash = v.indexOf('#');
                return hash > 0 ? v.substring(0, hash) : v;
            }
        }
        return null;
    }

    private static String randomState() {
        return java.util.UUID.randomUUID().toString().replace("-", "");
    }

    private static String hostOf(String url) {
        try {
            return new java.net.URL(url).getHost();
        } catch (Exception e) {
            return url;
        }
    }

    private static String enc(String value) {
        try {
            return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static final class CredentialHolder {
        final String username;
        final String secret;
        CredentialHolder(String username, String secret) {
            this.username = username;
            this.secret = secret;
        }
    }
}
