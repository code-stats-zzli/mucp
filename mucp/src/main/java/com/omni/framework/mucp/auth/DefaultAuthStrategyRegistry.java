package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.auth.support.ApiKeyStrategy;
import com.omni.framework.mucp.auth.support.BasicStrategy;
import com.omni.framework.mucp.auth.support.DefaultAuthStrategies;
import com.omni.framework.mucp.auth.support.FormLoginOptions;
import com.omni.framework.mucp.auth.support.FormLoginStrategy;
import com.omni.framework.mucp.auth.support.PasswordStrategy;
import com.omni.framework.mucp.auth.support.TokenExchangeStrategy;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 默认授权策略注册表：四层来源叠加，配置层首次取用时才实例化。
 *
 * <pre>
 *   内置模板默认  &lt;  SPI 文件  &lt;  配置  &lt;  代码 register()
 * </pre>
 *
 * <p>配置层懒实例化的原因：一个类名拼错不应该让整个 {@code MucpConfig} 建不起来。
 * 启动期只记描述，取用时才反射——跟驱动类加载下沉到建连是同一条原则。</p>
 */
public class DefaultAuthStrategyRegistry implements AuthStrategyRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultAuthStrategyRegistry.class);

    /** 内置模板名 → 构造方式；配置里 {@code template:} 就是命中这里。 */
    private static final String TEMPLATE_FORM_LOGIN = "form-login";
    private static final String TEMPLATE_TOKEN_EXCHANGE = "token-exchange";
    private static final String TEMPLATE_BASIC = "basic";
    private static final String TEMPLATE_PASSWORD = "password";
    private static final String TEMPLATE_API_KEY = "api-key";

    private final MucpConfig config;

    /** 基础层：内置 + SPI + 连接器域声明，可被配置覆盖。 */
    private final Map<String, AuthStrategy> base = new LinkedHashMap<String, AuthStrategy>();

    /** 代码层：显式注册，优先级最高。 */
    private final Map<String, AuthStrategy> explicit = new LinkedHashMap<String, AuthStrategy>();

    /** 配置层实例化结果缓存。 */
    private final Map<String, AuthStrategy> configured = new ConcurrentHashMap<String, AuthStrategy>();

    public DefaultAuthStrategyRegistry(MucpConfig config) {
        this.config = config;
        registerDefault(DefaultAuthStrategies.FORM_COOKIE);
        registerDefault(DefaultAuthStrategies.TOKEN_HEADER);
        registerDefault(DefaultAuthStrategies.BASIC);
        registerDefault(DefaultAuthStrategies.API_KEY);
        registerDefault(DefaultAuthStrategies.PASSWORD);
        registerDefault(DefaultAuthStrategies.IMAP_PASSWORD);
        registerDefault(DefaultAuthStrategies.NONE);
        loadSpi();
    }

    /** SPI 发现：外部 jar 在 {@code META-INF/services/...AuthStrategy} 声明实现类即可。 */
    private void loadSpi() {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = DefaultAuthStrategyRegistry.class.getClassLoader();
        }
        try {
            for (AuthStrategy strategy : ServiceLoader.load(AuthStrategy.class, loader)) {
                registerDefault(strategy);
                LOG.info("auth strategy discovered source=spi id={}", strategy.id());
            }
        } catch (java.util.ServiceConfigurationError e) {
            // 单个扩展声明错误不应让整个注册表不可用，取用时按 id 报错更精确
            LOG.warn("auth strategy spi load failed: {}", e.getMessage());
        }
    }

    @Override
    public void register(AuthStrategy strategy) {
        if (strategy != null && strategy.id() != null) {
            explicit.put(strategy.id(), strategy);
        }
    }

    @Override
    public void registerDefault(AuthStrategy strategy) {
        if (strategy != null && strategy.id() != null) {
            base.put(strategy.id(), strategy);
        }
    }

    @Override
    public AuthStrategy get(String id) {
        if (id == null || id.trim().isEmpty()) {
            return NoAuth.INSTANCE;
        }
        String key = id.trim();
        AuthStrategy strategy = explicit.get(key);
        if (strategy == null) {
            strategy = configured(key);
        }
        if (strategy == null) {
            strategy = base.get(key);
        }
        if (strategy == null) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED, "未知授权策略: " + id);
        }
        return strategy;
    }

    /**
     * 解析链：URL 显式 auth → 域默认 → 无认证。
     *
     * <p>末段是 {@link NoAuth}，不是某个具体策略。写死成 form-cookie 的话，
     * 一个没声明 auth 的数据库端点会被送去执行表单登录。</p>
     */
    @Override
    public AuthStrategy resolve(MucpUrl url) {
        if (url == null) {
            return NoAuth.INSTANCE;
        }
        String id = url.getAuth();
        if (id != null && !id.trim().isEmpty()) {
            return get(id);
        }
        String domainDefault = config.getCatalog() == null
                ? null : config.getCatalog().defaultAuth(url.getConnectorId());
        return domainDefault == null ? NoAuth.INSTANCE : get(domainDefault);
    }

    @Override
    public Collection<AuthStrategy> all() {
        Map<String, AuthStrategy> merged = new LinkedHashMap<String, AuthStrategy>(base);
        merged.putAll(configured);
        merged.putAll(explicit);
        return new ArrayList<AuthStrategy>(merged.values());
    }

    /** 清空配置层缓存：目录被替换或配置重载后调用。 */
    @Override
    public void refresh() {
        configured.clear();
    }

    /** 配置层：首次取用时按描述符构建，结果缓存。 */
    private AuthStrategy configured(String id) {
        AuthStrategy cached = configured.get(id);
        if (cached != null) {
            return cached;
        }
        MucpConfig.AuthStrategyConfig spec = config.getAuthStrategies().get(id);
        if (spec == null) {
            return null;
        }
        AuthStrategy built = build(spec);
        if (built == null) {
            return null;
        }
        configured.put(id, built);
        LOG.info("auth strategy built source=config id={} template={} class={}",
                id, spec.getTemplate(), spec.getClassName());
        return built;
    }

    /** 模板优先于类名：写了 template 就是参数化内置，否则才反射自定义类。 */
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

    private static int intValue(String raw) {
        try {
            return raw == null ? 0 : Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String trim(String raw) {
        return raw == null || raw.trim().isEmpty() ? null : raw.trim();
    }
}
