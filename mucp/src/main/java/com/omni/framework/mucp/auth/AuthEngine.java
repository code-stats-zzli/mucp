package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.auth.support.ApiKeyStrategy;
import com.omni.framework.mucp.auth.support.BasicStrategy;
import com.omni.framework.mucp.auth.support.DefaultAuthStrategies;
import com.omni.framework.mucp.auth.support.FormLoginOptions;
import com.omni.framework.mucp.auth.support.FormLoginStrategy;
import com.omni.framework.mucp.auth.support.MockAuthStrategy;
import com.omni.framework.mucp.auth.support.PasswordStrategy;
import com.omni.framework.mucp.auth.support.TokenExchangeStrategy;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 认证引擎：主架构唯一的认证权威，把 {@link AuthFlow} 五阶段与策略解析收在一处。
 *
 * <p>两层职责：</p>
 * <ol>
 *   <li><b>注册与解析</b>：内置/配置/SPI/代码注册的认证流，按 URL 解析出该用哪条流
 *       （URL 显式 auth → 域默认 → 无认证）；单步策略由 {@link StrategyAuthFlow} 包装成流。</li>
 *   <li><b>状态机门面</b>：prepare → challenge → verify → resume → refresh → revoke，
 *       跨请求挂起态存 {@link AuthAttemptStore}，成功的 {@link SecurityContext} 按引用缓存。</li>
 * </ol>
 *
 * <p>驱动建连只调 {@link #authenticate(MucpUrl, Credential)} 一步：内部解析流并执行，
 * 产出连接持有的 {@link SecurityContext}。多步流（CAS / 验证码）由上层用门面分步驱动。</p>
 */
public final class AuthEngine {

    private static final Logger LOG = LoggerFactory.getLogger(AuthEngine.class);

    private static final String TEMPLATE_FORM_LOGIN = "form-login";
    private static final String TEMPLATE_TOKEN_EXCHANGE = "token-exchange";
    private static final String TEMPLATE_BASIC = "basic";
    private static final String TEMPLATE_PASSWORD = "password";
    private static final String TEMPLATE_API_KEY = "api-key";

    /** 流注册表：id → AuthFlow。代码注册优先级最高，内置为基线。 */
    private final ConcurrentMap<String, AuthFlow> flows = new ConcurrentHashMap<String, AuthFlow>();
    private final Map<String, AuthFlow> base = new LinkedHashMap<String, AuthFlow>();
    private final ConcurrentMap<String, AuthFlow> configured =
            new ConcurrentHashMap<String, AuthFlow>();

    private final AuthAttemptStore attempts;
    private final ConcurrentMap<String, SecurityContext> contexts =
            new ConcurrentHashMap<String, SecurityContext>();

    /** 配置与运行时：延迟注入（config 持有本引擎，构造期拿不到）。 */
    private MucpConfig config;
    private RuntimeOptions runtime = new RuntimeOptions();

    public AuthEngine() {
        this(new InMemoryAuthAttemptStore());
    }

    public AuthEngine(AuthAttemptStore attempts) {
        this.attempts = attempts == null ? new InMemoryAuthAttemptStore() : attempts;
        registerBuiltins();
        loadSpi();
    }

    // ===== 装配：配置、运行时、注册 =====

    public void configure(MucpConfig config) {
        if (config != null) {
            this.config = config;
            this.runtime = config.runtime();
        }
    }

    public void bind(RuntimeOptions runtime) {
        if (runtime != null) {
            this.runtime = runtime;
        }
    }

    /** 代码层注册（最高优先级）：认证流或单步策略。 */
    public void register(AuthFlow flow) {
        if (flow != null && flow.id() != null) {
            flows.put(flow.id(), flow);
        }
    }

    public void register(AuthStrategy strategy) {
        if (strategy != null && strategy.id() != null) {
            flows.put(strategy.id(), new StrategyAuthFlow(strategy));
        }
    }

    /** 基线层注册：内置模板与连接器域声明，可被配置/代码覆盖。 */
    public void registerDefault(AuthStrategy strategy) {
        if (strategy != null && strategy.id() != null) {
            base.put(strategy.id(), new StrategyAuthFlow(strategy));
        }
    }

    /** 按 id 取流：代码层 → 配置层 → 基线层，找不到返回 null。 */
    public AuthFlow flow(String id) {
        if (id == null || id.trim().isEmpty()) {
            return null;
        }
        AuthFlow found = flows.get(id);
        if (found == null) {
            found = configured(id);
        }
        if (found == null) {
            found = base.get(id);
        }
        return found;
    }

    /** 按 id 取单步策略（供诊断与兼容按策略 id 查询的场景）；未知 id 报错。 */
    public AuthStrategy get(String id) throws MucpException {
        AuthFlow flow = requireFlow(id);
        return flow instanceof StrategyAuthFlow ? ((StrategyAuthFlow) flow).legacy() : null;
    }

    /** 配置重载后清配置层缓存。 */
    public void refresh() {
        configured.clear();
    }

    public Collection<AuthFlow> all() {
        Map<String, AuthFlow> merged = new LinkedHashMap<String, AuthFlow>(base);
        merged.putAll(configured);
        merged.putAll(flows);
        return new ArrayList<AuthFlow>(merged.values());
    }

    public AuthAttemptStore attempts() { return attempts; }

    private void registerBuiltins() {
        registerDefault(DefaultAuthStrategies.FORM_COOKIE);
        registerDefault(DefaultAuthStrategies.TOKEN_HEADER);
        registerDefault(DefaultAuthStrategies.BASIC);
        registerDefault(DefaultAuthStrategies.API_KEY);
        registerDefault(DefaultAuthStrategies.PASSWORD);
        registerDefault(DefaultAuthStrategies.IMAP_PASSWORD);
        registerDefault(DefaultAuthStrategies.NONE);
    }

    /** SPI 发现：外部 jar 声明 AuthStrategy 或 AuthFlow 实现即自动注册。 */
    private void loadSpi() {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = AuthEngine.class.getClassLoader();
        }
        try {
            for (AuthStrategy strategy : ServiceLoader.load(AuthStrategy.class, loader)) {
                registerDefault(strategy);
                LOG.info("auth strategy discovered source=spi id={}", strategy.id());
            }
            for (AuthFlow flow : ServiceLoader.load(AuthFlow.class, loader)) {
                register(flow);
                LOG.info("auth flow discovered source=spi id={}", flow.id());
            }
        } catch (java.util.ServiceConfigurationError e) {
            LOG.warn("auth spi load failed: {}", e.getMessage());
        }
    }

    /**
     * 解析链：URL 显式 auth → 域默认 → 无认证。
     *
     * <p>末段是 none，不是某个具体策略。mock 不在这里——它是运行时装配决定，
     * 由驱动骨架在 AUTH 步骤最前面判断，保证任何驱动在 mock 下都不联网。</p>
     */
    public AuthFlow resolve(MucpUrl url) throws MucpException {
        String id = url == null ? null : url.getAuth();
        if (id != null && !id.trim().isEmpty()) {
            return requireFlow(id.trim());
        }
        String domainDefault = config == null || config.getCatalog() == null
                ? null : config.getCatalog().defaultAuth(url == null ? null : url.getConnectorId());
        return domainDefault == null
                ? requireFlow(NoAuth.INSTANCE.id()) : requireFlow(domainDefault);
    }

    private AuthFlow requireFlow(String id) throws MucpException {
        AuthFlow found = flows.get(id);
        if (found == null) {
            found = configured(id);
        }
        if (found == null) {
            found = base.get(id);
        }
        if (found == null) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED, "未注册的认证流: " + id);
        }
        return found;
    }

    /** 配置层：首次取用时按描述符构建策略并包装成流，结果缓存。 */
    private AuthFlow configured(String id) {
        AuthFlow cached = configured.get(id);
        if (cached != null) {
            return cached;
        }
        if (config == null) {
            return null;
        }
        MucpConfig.AuthStrategyConfig spec = config.getAuthStrategies().get(id);
        if (spec == null) {
            return null;
        }
        AuthStrategy built = build(spec);
        if (built == null) {
            return null;
        }
        AuthFlow flow = new StrategyAuthFlow(built);
        configured.put(id, flow);
        LOG.info("auth flow built source=config id={} template={} class={}",
                id, spec.getTemplate(), spec.getClassName());
        return flow;
    }

    private AuthStrategy build(MucpConfig.AuthStrategyConfig spec) {
        String template = trim(spec.getTemplate());
        if (template != null) {
            return fromTemplate(template, spec);
        }
        String className = trim(spec.getClassName());
        if (className == null) {
            return null;
        }
        try {
            Class<?> clazz = Class.forName(className);
            if (!AuthStrategy.class.isAssignableFrom(clazz)) {
                throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                        "授权策略类未实现 AuthStrategy: " + className);
            }
            return (AuthStrategy) clazz.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "授权策略反射加载失败: " + className, e);
        }
    }

    private AuthStrategy fromTemplate(String template, MucpConfig.AuthStrategyConfig spec) {
        Map<String, String> options = spec.getOptions() == null
                ? new LinkedHashMap<String, String>() : spec.getOptions();
        if (TEMPLATE_PASSWORD.equals(template)) {
            return new PasswordStrategy(spec.getId());
        }
        if (TEMPLATE_BASIC.equals(template)) {
            return new BasicStrategy(spec.getId(), trim(options.get("headerName")));
        }
        if (TEMPLATE_API_KEY.equals(template)) {
            return new ApiKeyStrategy(spec.getId(), trim(options.get("headerName")));
        }
        FormLoginOptions form = FormLoginOptions.defaults()
                .loginPath(trim(options.get("loginPath")))
                .method(trim(options.get("method")))
                .contentType(trim(options.get("contentType")))
                .usernameField(trim(options.get("usernameField")))
                .passwordField(trim(options.get("passwordField")))
                .headerName(trim(options.get("headerName")))
                .fields(spec.getFields())
                .timeoutMs(intValue(options.get("timeoutMs")));
        if (trim(options.get("scheme")) != null) {
            form.scheme(AuthScheme.of(options.get("scheme")));
        }
        if (spec.getHeaders() != null) {
            for (Map.Entry<String, String> entry : spec.getHeaders().entrySet()) {
                form.header(entry.getKey(), entry.getValue());
            }
        }
        if (TEMPLATE_TOKEN_EXCHANGE.equals(template)) {
            return new TokenExchangeStrategy(spec.getId(), form);
        }
        if (TEMPLATE_FORM_LOGIN.equals(template)) {
            return new FormLoginStrategy(spec.getId(), form);
        }
        throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                "未知授权模板: " + template + "（策略 " + spec.getId() + "）");
    }

    // ===== 一步认证：驱动建连唯一入口 =====

    /**
     * 建连期一步认证：解析流 → prepare → 执行 → 返回连接持有的 SecurityContext。
     *
     * <p>单步流直接产出；可恢复流（CAS 自动化）在内部注入端点与凭证后走 verify。
     * 失败抛 MucpException，由驱动骨架关闭句柄并上抛。</p>
     */
    public SecurityContext authenticate(MucpUrl url, Credential credential) throws MucpException {
        // mock 是运行时装配决定，优先于端点声明：任何流在 mock 下都不联网
        AuthFlow flow = runtime.isMock()
                ? new StrategyAuthFlow(MockAuthStrategy.INSTANCE)
                : resolve(url);
        String ref = url == null ? null : url.getCredential();
        Principal principal = Principal.of(ref, credential);
        FlowOptions options = FlowOptions.empty();
        PreparedAuth prepared = flow.prepare(url, principal, options);
        AuthAttempt attempt = AuthAttempt.create(flow.id(), prepared.state(), prepared.endpointKey(),
                prepared.expiresAt() > 0 ? prepared.expiresAt() - prepared.createdAt() : 0L);
        attempts.save(attempt);
        Prepared pack = new Prepared(attempt, flow.challenge(prepared), prepared);
        AuthOutcome outcome = execute(flow, pack,
                credential == null ? null : credential.getUsername(),
                credential == null ? null : credential.getSecret());
        if (!outcome.success()) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "认证失败: " + (outcome.message() == null ? flow.id() : outcome.message()));
        }
        return outcome.context();
    }

    // ===== 状态机门面：多步流分步驱动 =====

    /** 阶段 1+2：准备并产出挑战。返回 attemptId 供后续 resume。 */
    public Prepared prepared(String flowId, MucpUrl url, Principal principal, FlowOptions options)
            throws MucpException {
        AuthFlow flow = requireFlow(flowId);
        PreparedAuth auth = flow.prepare(url, principal, options);
        AuthAttempt attempt = AuthAttempt.create(flowId, auth.state(), auth.endpointKey(),
                auth.expiresAt() > 0 ? auth.expiresAt() - auth.createdAt() : 0L);
        attempts.save(attempt);
        AuthChallenge challenge = flow.challenge(auth);
        return new Prepared(attempt, challenge, auth);
    }

    /**
     * 阶段 3：一次性执行完整认证（无挑战场景，如 CAS 自动化、单步流）。
     */
    public AuthOutcome verifyDirect(String flowId, Prepared prepared,
                                    String username, String secret) throws MucpException {
        return execute(requireFlow(flowId), prepared, username, secret);
    }

    /** 用给定的流对象执行一次性认证（authenticate 与 verifyDirect 共用，免按 id 再查表）。 */
    private AuthOutcome execute(AuthFlow flow, Prepared prepared,
                                String username, String secret) throws MucpException {
        if (!flow.resumable()) {
            AuthOutcome direct = flow.verifyDirect(prepared.auth);
            if (direct.success()) {
                cache(direct.context());
            }
            return direct;
        }
        AuthAttempt attempt = prepared.attempt;
        Map<String, String> data = new LinkedHashMap<String, String>(attempt.data());
        if (prepared.auth != null && prepared.auth.options() != null) {
            String loginUrl = prepared.auth.options().get("loginUrl");
            String serviceUrl = prepared.auth.options().get("serviceUrl");
            if (loginUrl != null) {
                data.put("cas.loginUrl", loginUrl);
            }
            if (serviceUrl != null) {
                data.put("cas.serviceUrl", serviceUrl);
            }
        }
        if (username != null) {
            data.put("cred.username", username);
            data.put("cred.secret", secret);
            data.put("principal.name", username);
        }
        AuthAttempt filled = attempt.with(attempt.phase(), null, data);
        attempts.save(filled);
        AuthOutcome outcome = flow.verify(filled, AuthAnswer.of(attempt.attemptId(), null));
        if (outcome.success()) {
            cache(outcome.context());
        }
        return outcome;
    }

    /** 阶段 3（resume）：携带挑战应答继续。attempt 被原子消费，防重放。 */
    public AuthOutcome resume(String attemptId, AuthAnswer answer) throws MucpException {
        if (answer == null || !attemptId.equals(answer.attemptId())) {
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_ATTEMPT_REPLAY, "attemptId 不匹配");
        }
        AuthAttempt attempt = attempts.take(attemptId);
        if (attempt == null) {
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_ATTEMPT_REPLAY, "attempt 不存在或已消费");
        }
        AuthFlow flow = requireFlow(attempt.flowId());
        if (attempt.state() != null && answer.state() != null
                && !attempt.state().equals(answer.state())) {
            return AuthOutcome.failed(MucpErrorCode.MUCP_AUTH_ATTEMPT_REPLAY, "state 校验失败");
        }
        AuthOutcome outcome = flow.verify(attempt, answer);
        if (outcome.success()) {
            cache(outcome.context());
        }
        return outcome;
    }

    /** 续期：刷新后回填 context 仓库，所有 Lease 立即可见。 */
    public SecurityContext refresh(String contextRef) throws MucpException {
        SecurityContext old = contexts.get(contextRef);
        if (old == null) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED, "context 不存在: " + contextRef);
        }
        AuthFlow flow = requireFlow(old.flowId());
        SecurityContext fresh = flow.refresh(old);
        cache(fresh);
        return fresh;
    }

    public SecurityContext context(String contextRef) {
        return contexts.get(contextRef);
    }

    public void revoke(String contextRef) {
        SecurityContext ctx = contexts.remove(contextRef);
        if (ctx != null) {
            flow(ctx.flowId()).revoke(ctx);
        }
    }

    private void cache(SecurityContext ctx) {
        if (ctx != null && ctx.contextRef() != null) {
            contexts.put(ctx.contextRef(), ctx);
        }
    }

    private static String trim(String raw) {
        return raw == null || raw.trim().isEmpty() ? null : raw.trim();
    }

    private static int intValue(String raw) {
        try {
            return raw == null ? 0 : Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** prepared 三元组：挂起态 + 挑战 + 准备输入。 */
    public static final class Prepared {
        public final AuthAttempt attempt;
        public final AuthChallenge challenge;
        public final PreparedAuth auth;

        public Prepared(AuthAttempt attempt, AuthChallenge challenge, PreparedAuth auth) {
            this.attempt = attempt;
            this.challenge = challenge;
            this.auth = auth;
        }

        public String attemptId() { return attempt.attemptId(); }
        public boolean needsUser() { return challenge != null && challenge.requiresUser(); }
        public Map<String, String> describe() {
            Map<String, String> m = new LinkedHashMap<String, String>();
            m.put("attemptId", attemptId());
            m.put("challengeType", challenge == null ? "NONE" : challenge.type().name());
            m.put("instruction", challenge == null ? null : challenge.instruction());
            return Collections.unmodifiableMap(m);
        }
    }
}
