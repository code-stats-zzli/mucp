package com.omni.framework.mucp.driver.support;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.auth.AuthContext;
import com.omni.framework.mucp.auth.AuthMode;
import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.AuthStrategy;
import com.omni.framework.mucp.auth.AuthStrategyRegistry;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.NoAuth;
import com.omni.framework.mucp.auth.support.MockAuthStrategy;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.Connector;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.connector.support.DefaultConnection;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 抽象驱动基类：建连流程固定为四步，授权是其中固定的一步。
 *
 * <pre>
 *   getConnection(url, credential)                    ← 唯一入口，final
 *     ├─ load()                                       LOAD：底层驱动类只加载一次
 *     ├─ openNative(driverClass, url, credential)     CONNECT：子类唯一钩子，返回原生句柄
 *     ├─ authenticate(url, credential, handle)        AUTH：final，骨架无条件执行
 *     └─ newConnection(url, handle, auth)             包装：连接一定带授权上下文
 * </pre>
 *
 * <p>mock 不是驱动的分支：运行时 mock=true 时由 {@link #strategyFor} 换成
 * {@link MockAuthStrategy}，仍然走同一条 AUTH 步骤。驱动无法覆写授权是否执行。</p>
 *
 * <p><b>授权不是 Web 的私有流程。</b>任何驱动继承本类即获得完整授权能力：
 * 解析链（URL 显式 auth → 域默认 → 无认证）、策略执行、携带方式、会话审计字段，
 * 一行代码都不用写。新增一个域不会出现"连固定流程都不具备"的情况。</p>
 *
 * <p><b>不走授权是一次声明。</b>{@link #authMode()} 返回 EMBEDDED（原生建连已认证）
 * 或 NONE（不认证），而不是"忘了实现"——两者都会在会话记录与审计里留下痕迹。</p>
 *
 * <p>子类交不出连接：{@link #newConnection} 是 final，驱动只能提供原生句柄。
 * 这样"绕过授权直接拼一个连接"在类型层面就不可能。</p>
 */
public abstract class AbstractDriver implements MucpDriver {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractDriver.class);

    /** 配置侧覆盖（可为 null，表示完全使用代码侧声明）。 */
    protected MucpCatalog.Driver spec;

    /** LOAD 的产物：类加载只做一次，建连复用同一个 Class。 */
    private volatile Class<?> loadedClass;

    /** 运行时选项、授权策略注册表与本连接器的能力层，由驱动注册表在装配时注入。 */
    private RuntimeOptions runtime = new RuntimeOptions();
    private AuthStrategyRegistry strategies;
    private Connector capability;

    protected AbstractDriver() {
    }

    @Override
    public void configure(MucpCatalog.Driver spec) {
        if (spec != null) {
            this.spec = spec;
        }
    }

    @Override
    public void bind(RuntimeOptions runtime, AuthStrategyRegistry strategies,
                     Connector capability) {
        if (runtime != null) {
            this.runtime = runtime;
        }
        this.strategies = strategies;
        this.capability = capability;
    }

    /** 运行时选项：mock / 超时等，来自唯一一份 RuntimeOptions。 */
    protected RuntimeOptions runtime() {
        return runtime;
    }

    /** 授权策略注册表：按 URL 的 auth 唯一 id 取策略，缺省走解析链。 */
    protected AuthStrategyRegistry authStrategies() {
        return strategies;
    }

    /** 本连接器的能力层；未注入时为 null，能力调用会明确拒绝。 */
    protected Connector capability() {
        return capability;
    }

    @Override
    public Class<?> load() throws MucpException {
        Class<?> cached = loadedClass;
        if (cached != null) {
            return cached;
        }
        String className = resolveDriverClassName();
        if (className == null || className.trim().isEmpty()) {
            LOG.debug("driver {} needs no external class", id());
            return null;
        }
        Class<?> loaded = loadClass(className.trim());
        loadedClass = loaded;
        return loaded;
    }

    @Override
    public final MucpConnection getConnection(MucpUrl url, Credential credential) throws MucpException {
        Class<?> driverClass = load();
        Object handle = openNative(driverClass, url, credential);
        AuthContext auth;
        try {
            auth = authenticate(url, credential, handle);
        } catch (MucpException e) {
            close(handle);
            throw e;
        } catch (RuntimeException e) {
            close(handle);
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "授权失败: " + url.getHost() + ":" + url.getPort() + "（驱动 " + id() + "）", e);
        }
        LOG.debug("driver {} authenticated mode={} endpoint={}", id(), authMode(), url.endpoint());
        return newConnection(url, handle, auth);
    }

    /**
     * 子类唯一钩子：创建原生句柄，不做授权。
     *
     * <p>Web 在这里只建一个空会话容器（Cookie 要有地方放），登录由下一步统一执行；
     * 数据库 / SSH / 邮件在这里完成协议级认证，下一步按 EMBEDDED 只登记结果。</p>
     */
    protected abstract Object openNative(Class<?> driverClass, MucpUrl url, Credential credential)
            throws MucpException;

    /**
     * 授权步骤，final，骨架无条件执行；默认实现即完整流程。
     *
     * <p>返回 {@link AuthContext} 值而不是 Supplier：活状态已经在上下文的
     * {@code stateSource} 里（由 {@link #adopt} 接进句柄），外层再包一层函数
     * 没有增加表达力，只多一次间接。</p>
     */
    protected final AuthContext authenticate(MucpUrl url, Credential credential, Object handle)
            throws MucpException {
        AuthMode mode = authMode();
        if (mode == AuthMode.NONE) {
            return AuthContext.none();
        }
        if (mode == AuthMode.EMBEDDED) {
            return AuthContext.embedded(embeddedState(url, credential));
        }
        AuthStrategy strategy = strategyFor(url);
        // 建连期是唯一同时持有 URL、凭证、授权态与句柄的地方：续期所需的全部输入在此装配
        AuthContext authenticated = AuthContext.login(
                strategy.login(url, credential), strategy, url, credential);
        return adopt(handle, authenticated, credential);
    }

    /** 授权模式：默认走策略；子类改这里才能声明跳过。 */
    protected AuthMode authMode() {
        return AuthMode.LOGIN;
    }

    /** 原生建连已认证时的登记：只用于会话记录与审计，不产生请求头。 */
    protected AuthState embeddedState(MucpUrl url, Credential credential) {
        return AuthState.of(AuthScheme.PASSWORD, null, credentialRef(url), 0L);
    }

    /**
     * 把授权态装进句柄的钩子；默认不接句柄，返回快照。
     *
     * <p>Web 驱动在这里把 Cookie 收进容器，并用 {@link AuthContext#with} 接上
     * 实时读源与回填出口。它是"状态放哪里"的钩子，不是"要不要授权"的开关。</p>
     */
    protected AuthContext adopt(Object handle, AuthContext auth, Credential credential) {
        return auth;
    }

    /**
     * 解析链：mock 策略 → URL 显式 auth → 域默认 → 无认证。
     *
     * <p>mock 在最前面，因为它是运行时装配决定，不是端点声明；这样任何驱动
     * 在 mock 下都自动获得一个不联网的授权态，无需覆写 AUTH 步骤。</p>
     */
    protected AuthStrategy strategyFor(MucpUrl url) {
        if (runtime.isMock()) {
            return MockAuthStrategy.INSTANCE;
        }
        if (strategies == null) {
            return NoAuth.INSTANCE;
        }
        AuthStrategy resolved = strategies.resolve(url);
        return resolved == null ? NoAuth.INSTANCE : resolved;
    }

    /** 构造完整连接：连接只能由骨架产生，子类交不出。 */
    protected final MucpConnection newConnection(MucpUrl url, Object nativeHandle, AuthContext auth) {
        return new DefaultConnection(url, nativeHandle, this, capability, runtime, auth);
    }

    /** 凭据定位符：只描述"用的是哪套凭据"，不含任何原文。 */
    protected String credentialRef(MucpUrl url) {
        String system = url.getSystemType() != null ? url.getSystemType()
                : (url.getConnectorId() == null ? "mucp" : url.getConnectorId());
        String prefix = "passwordref://";
        if ("mail-connector".equals(url.getConnectorId())) {
            prefix = "mailref://";
        }
        return prefix + system + "/" + url.getHost()
                + (url.getPort() == null ? "" : ":" + url.getPort());
    }

    /**
     * 解析驱动类名：配置 options.driverClass → databaseType 映射 → 子类默认。
     *
     * <p>这是唯一的类名来源。URL 不再承载 {@code driverClass}——驱动已由注册表
     * {@code configure()} 时注入，URL 再传一份就是第三条通道，会让"以谁为准"无从判断。</p>
     */
    protected String resolveDriverClassName() {
        if (spec != null) {
            String configured = spec.getOptions().get("driverClass");
            if (configured != null && !configured.trim().isEmpty()) {
                return configured;
            }
            String databaseType = spec.getOptions().get("databaseType");
            if (databaseType != null && !databaseType.trim().isEmpty()) {
                String mapped = databaseDriverClass(databaseType);
                if (mapped != null) {
                    return mapped;
                }
            }
        }
        return defaultDriverClass();
    }

    /** 数据库类型 → 默认 JDBC 驱动类名。 */
    public static String databaseDriverClass(String databaseType) {
        if (databaseType == null) {
            return null;
        }
        String type = databaseType.trim().toLowerCase();
        if ("mysql".equals(type) || "mariadb".equals(type) || "tidb".equals(type)
                || "oceanbase".equals(type) || "starrocks".equals(type)) {
            return "com.mysql.cj.jdbc.Driver";
        }
        if ("postgresql".equals(type) || "pg".equals(type) || "kingbase".equals(type)
                || "gaussdb".equals(type)) {
            return "org.postgresql.Driver";
        }
        if ("oracle".equals(type)) {
            return "oracle.jdbc.OracleDriver";
        }
        if ("sqlserver".equals(type) || "mssql".equals(type)) {
            return "com.microsoft.sqlserver.jdbc.SQLServerDriver";
        }
        if ("dm".equals(type)) {
            return "dm.jdbc.driver.DmDriver";
        }
        if ("db2".equals(type)) {
            return "com.ibm.db2.jcc.DB2Driver";
        }
        if ("h2".equals(type)) {
            return "org.h2.Driver";
        }
        return null;
    }

    /** 子类默认驱动类名；返回 null 表示无需加载外部类（如 Web 用 JDK HttpURLConnection）。 */
    protected String defaultDriverClass() {
        return null;
    }

    /** 先试驱动自身类加载器（下载驱动与自带 jar 同源），再回落线程上下文加载器。 */
    private Class<?> loadClass(String className) throws MucpException {
        Class<?> loaded = loadQuietly(className, getClass().getClassLoader());
        if (loaded == null) {
            loaded = loadQuietly(className, Thread.currentThread().getContextClassLoader());
        }
        if (loaded == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动类加载失败: " + className + "（驱动 " + id() + "）");
        }
        return loaded;
    }

    private static Class<?> loadQuietly(String className, ClassLoader loader) {
        if (loader == null) {
            return null;
        }
        try {
            return Class.forName(className, true, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    @Override
    public void close(Object nativeHandle) {
        if (nativeHandle == null) {
            return;
        }
        closeNative(nativeHandle);
    }

    /** 释放驱动创建的原生资源；无原生资源时留空。 */
    protected abstract void closeNative(Object nativeHandle);

    /** URL 参数读取：参数段没有时给默认值。 */
    protected static String prop(MucpUrl url, String key, String defaultValue) {
        return url == null ? defaultValue : url.param(key, defaultValue);
    }
}
