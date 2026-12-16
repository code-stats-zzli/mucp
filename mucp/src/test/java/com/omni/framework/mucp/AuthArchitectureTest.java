package com.omni.framework.mucp;

import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.AuthStrategy;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.auth.AuthAttempt;
import com.omni.framework.mucp.auth.AuthChallenge;
import com.omni.framework.mucp.auth.AuthOutcome;
import com.omni.framework.mucp.auth.FlowOptions;
import com.omni.framework.mucp.auth.InMemoryAuthAttemptStore;
import com.omni.framework.mucp.auth.Principal;
import com.omni.framework.mucp.auth.SecurityContext;
import com.omni.framework.mucp.auth.StrategyAuthFlow;
import com.omni.framework.mucp.auth.AuthEngine;
import com.omni.framework.mucp.auth.cas.CasAuthFlow;
import com.omni.framework.mucp.auth.cas.CasHttp;
import com.omni.framework.mucp.auth.cas.CasPrincipal;
import com.omni.framework.mucp.auth.cas.InMemoryCookieJar;
import com.omni.framework.mucp.auth.cas.RegexFormParser;
import com.omni.framework.mucp.auth.cas.TicketValidator;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 认证架构契约：状态机、单步流、CAS 纯 HTTP 六步、挂起恢复、防重放。 */
class AuthArchitectureTest {

    private static final String EXEC_A = "execution=e1s1";

    /** 假 CAS Server：动态字段每次不同，POST 成功发 302 ticket，收 JSESSIONID。 */
    private static final class FakeCas implements CasHttp {
        final ConcurrentMap<String, String> tickets = new ConcurrentHashMap<String, String>();
        boolean captcha = false;
        boolean firstFormMatches = true;

        @Override public String id() { return "fake"; }

        @Override
        public Response get(String url, String cookieHeader) {
            if (url.contains("/app/profile")) {
                return new Response(200, "ok", null, Arrays.asList("JSESSIONID=BIZ-SESSION; Path=/"));
            }
            String execution = firstFormMatches ? EXEC_A : "execution=e" + System.nanoTime();
            String form = "<form action='http://cas.local/cas/login' method='POST'>"
                    + "<input type='hidden' name='execution' value='" + execution.split("=")[1] + "'/>"
                    + "<input type='hidden' name='_eventId' value='submit'/>"
                    + (captcha ? "<img src='/captcha.png'/>" : "")
                    + "</form>";
            return new Response(200, form, null, Arrays.asList("CASTGC=TGT-1; Path=/cas"));
        }

        @Override
        public Response post(String url, String body, String cookieHeader) {
            if (!body.contains("username=demo") || !body.contains("password=pass")) {
                return new Response(200, "<form><div class='error'>bad credentials</div></form>", null, null);
            }
            String ticket = "ST-12345";
            tickets.put(ticket, "demo");
            return new Response(302, "", "http://app.local/app/profile?ticket=" + ticket, null);
        }
    }

    private static final class FixedValidator implements TicketValidator {
        @Override public String id() { return "fixed"; }
        @Override
        public CasPrincipal validate(String ticket, String service) {
            if (!"ST-12345".equals(ticket)) {
                return null;
            }
            Map<String, String> attrs = new LinkedHashMap<String, String>();
            attrs.put("displayName", "Demo User");
            return new CasPrincipal("demo", attrs, null);
        }
    }

    private static Principal principal(String user, String pass) {
        return Principal.of("vault://test",
                new Credential("vault://test", Credential.Type.PASSWORD, user, pass));
    }

    private static FlowOptions options() {
        return FlowOptions.builder()
                .put("loginUrl", "http://cas.local/cas/login")
                .put("serviceUrl", "http://app.local/app/profile")
                .build();
    }

    private static MucpUrl url() {
        return MucpUrl.builder("cas.local", 80, "/cas/login").create();
    }

    private static CasAuthFlow cas(FakeCas http) {
        return new CasAuthFlow(new RegexFormParser(), new FixedValidator(),
                new InMemoryCookieJar(),
                new com.omni.framework.mucp.auth.cas.NoOpBrowserAdapter(), http, "captcha");
    }

    @Test
    void regexFormParserExtractsDynamicHiddenFields() {
        String html = "<form action='/cas/login' method='post'>"
                + "<input type='hidden' name='execution' value='e1s1'/>"
                + "<input type='hidden' name='lt' value='LT-xyz'/>"
                + "<input type='text' name='username'/></form>";
        RegexFormParser parser = new RegexFormParser();
        com.omni.framework.mucp.auth.cas.LoginFields fields =
                parser.parse(html, "http://cas.local/cas/login", null);
        assertEquals("POST", fields.method());
        assertEquals("http://cas.local/cas/login", fields.action());
        assertEquals("e1s1", fields.hidden().get("execution"));
        assertEquals("LT-xyz", fields.hidden().get("lt"));
        assertFalse(fields.hidden().containsKey("username"), "只收 hidden 字段");
    }

    @Test
    void casPureHttpHandshakeProducesSecurityContext() throws Exception {
        FakeCas http = new FakeCas();
        AuthEngine engine = new AuthEngine();
        engine.register(cas(http));

        AuthEngine.Prepared prepared = engine.prepared("cas", url(), principal("demo", "pass"), options());
        assertEquals("NONE", prepared.challenge.type().name(), "自动化模式无需浏览器");
        assertFalse(prepared.needsUser());

        AuthOutcome outcome = engine.verifyDirect("cas", prepared, "demo", "pass");
        assertTrue(outcome.success(), outcome.message());
        SecurityContext ctx = outcome.context();
        assertEquals("demo", ctx.principal().name());
        assertEquals("Demo User", ctx.claims().get("displayName"));
        assertEquals("form-cookie", ctx.state().scheme().code());
        assertNotNull(http.tickets.get("ST-12345"), "ticket 已签发并被校验");
        assertNotNull(engine.context(ctx.contextRef()), "context 已缓存，供 Lease 共享");
    }

    @Test
    void cookiesAreIsolatedByDomain() throws Exception {
        FakeCas http = new FakeCas();
        InMemoryCookieJar jar = new InMemoryCookieJar();
        jar.store("http://cas.local/cas/login", Arrays.asList("CASTGC=TGT; Path=/cas"));
        jar.store("http://app.local/app/profile", Arrays.asList("JSESSIONID=BIZ; Path=/"));
        assertTrue(jar.cookieHeader("http://cas.local/x").contains("CASTGC"));
        assertFalse(jar.cookieHeader("http://cas.local/x").contains("JSESSIONID"),
                "业务 Cookie 不得带到 CAS 域");
        assertTrue(jar.cookieHeader("http://app.local/y").contains("JSESSIONID"));
        assertFalse(jar.cookieHeader("http://app.local/y").contains("CASTGC"));
    }

    @Test
    void captchaTriggersChallengeAndResume() throws Exception {
        FakeCas http = new FakeCas();
        http.captcha = true;
        AuthEngine engine = new AuthEngine();
        engine.register(cas(http));

        AuthEngine.Prepared prepared = engine.prepared("cas", url(), principal("demo", "pass"), options());
        AuthOutcome first = engine.verifyDirect("cas", prepared, "demo", "pass");
        assertEquals(AuthOutcome.Kind.CHALLENGE_AGAIN, first.kind());
        assertEquals(AuthChallenge.class, first.nextChallenge().getClass());
        assertTrue(first.nextChallenge().mediaRef() != null || first.nextChallenge().type()
                == com.omni.framework.mucp.auth.ChallengeType.IMAGE_CAPTCHA);
    }

    @Test
    void attemptStoreTakeIsOneShot() {
        InMemoryAuthAttemptStore store = new InMemoryAuthAttemptStore();
        AuthAttempt a = AuthAttempt.create("cas", "state", "cas.local", 60_000L);
        store.save(a);
        assertNotNull(store.take(a.attemptId()));
        assertNull(store.take(a.attemptId()), "原子消费后不可重复取（防重放）");
    }

    @Test
    void attemptExpiresAndOverLimit() {
        AuthAttempt expired = new AuthAttempt("id", "cas", "s", "e", AuthAttempt.PHASE_PREPARED,
                null, 0, 3, System.currentTimeMillis() - 1, null);
        assertTrue(expired.expired());
        AuthAttempt over = new AuthAttempt("id", "cas", "s", "e", AuthAttempt.PHASE_PREPARED,
                null, 3, 3, System.currentTimeMillis() + 60_000L, null);
        assertTrue(over.overLimit());
    }

    @Test
    void singleStepFlowIsV1SpecialCase() throws Exception {
        AuthStrategy legacy = new AuthStrategy() {
            @Override public String id() { return "form-cookie"; }
            @Override
            public AuthState login(MucpUrl u, Credential c) {
                return AuthState.of(com.omni.framework.mucp.auth.AuthScheme.COOKIE,
                        "JSESSIONID=legacy", "sessionref://test", 0L);
            }
        };
        StrategyAuthFlow flow = new StrategyAuthFlow(legacy);
        assertEquals("form-cookie", flow.id());
        assertFalse(flow.resumable());
        assertEquals("NONE", flow.challenge(null).type().name());

        AuthEngine engine = new AuthEngine();
        engine.register(flow);
        AuthEngine.Prepared p = engine.prepared("form-cookie", url(), principal("demo", "pass"),
                FlowOptions.empty());
        AuthOutcome out = engine.verifyDirect("form-cookie", p, "demo", "pass");
        assertTrue(out.success());
        assertEquals("form-cookie", out.context().state().scheme().code());
    }

    @Test
    void engineRejectsUnknownFlow() {
        AuthEngine engine = new AuthEngine();
        assertThrowsMucp(() -> engine.prepared("nope", url(), principal("d", "p"), FlowOptions.empty()),
                MucpErrorCode.MUCP_AUTH_FAILED);
    }

    @Test
    void ticketExtractionHandlesFragment() {
        assertEquals("ST-1", CasAuthFlow.extractTicket("http://app?ticket=ST-1#frag"));
        assertEquals("ST-2", CasAuthFlow.extractTicket("http://app?a=b&ticket=ST-2"));
        assertNull(CasAuthFlow.extractTicket("http://app?a=b"));
    }

    private interface Throwing { void run() throws Exception; }

    private static void assertThrowsMucp(Throwing t, MucpErrorCode expected) {
        try {
            t.run();
        } catch (com.omni.framework.mucp.error.MucpException e) {
            assertEquals(expected, e.getCode());
            return;
        } catch (Exception e) {
            throw new AssertionError("expected MucpException", e);
        }
        throw new AssertionError("expected MucpException");
    }
}
