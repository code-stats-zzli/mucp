package com.omni.framework.mucp.driver.support;

import com.omni.framework.mucp.auth.AuthBroker;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.connector.support.DefaultMucpConnector;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 抽象驱动基类：四类驱动共享同一条模板，只留三个钩子。
 *
 * <pre>
 *   getConnection(url, credential)
 *     ├─ load()                              加载底层依赖（结果缓存，重复调用只加载一次）
 *     ├─ openNative(clazz, url, credential)  建原生句柄（数据库在此建 JDBC 连接）
 *     ├─ authorize(handle, credential, url)  驱动原生授权，默认视为已成功
 *     └─ new DefaultMucpConnector(...)       组装活连接，授权信息存在连接上
 *   close(handle) → closeNative(handle)
 * </pre>
 *
 * <p>驱动只认 {@link MucpUrl} + {@link Credential}：端点、参数、授权方案都在 URL 上，
 * 不再接收上层组装的配置对象。授权策略的介入由注入的 {@link AuthBroker} 完成。</p>
 */
public abstract class AbstractDriver implements MucpDriver {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractDriver.class);

    /** 配置侧覆盖（可为 null，表示完全使用代码侧声明）。 */
    protected MucpCatalog.Driver spec;

    /** LOAD 的产物：类加载只做一次，建连复用同一个 Class。 */
    private volatile Class<?> loadedClass;

    /** 授权代理与本连接器的能力层，由驱动注册表在装配时注入。 */
    private AuthBroker authBroker;
    private ConnectorSpi capability;

    protected AbstractDriver() {
    }

    @Override
    public void configure(MucpCatalog.Driver spec) {
        if (spec != null) {
            this.spec = spec;
        }
    }

    @Override
    public void bind(AuthBroker authBroker, ConnectorSpi capability) {
        this.authBroker = authBroker;
        this.capability = capability;
    }

    /** 本连接器的能力层；未注入时为 null，能力调用会明确拒绝。 */
    protected ConnectorSpi capability() {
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
    public final MucpConnector getConnection(MucpUrl url, Credential credential) throws MucpException {
        Class<?> driverClass = resolveClass(url);
        Object nativeHandle = openNative(driverClass, url, credential);
        AuthResult auth = authorizeConnection(nativeHandle, credential, url);
        return new DefaultMucpConnector(url, nativeHandle, auth, this, capability);
    }

    /** URL 上显式给了 driverClass 时以它为准，否则用 load() 的结果。 */
    private Class<?> resolveClass(MucpUrl url) throws MucpException {
        String runtime = url.param("driverClass");
        Class<?> driverClass = load();
        if (runtime != null && !runtime.trim().isEmpty()
                && (driverClass == null || !driverClass.getName().equals(runtime.trim()))) {
            driverClass = loadClass(runtime.trim());
            loadedClass = driverClass;
        }
        return driverClass;
    }

    /**
     * 解析驱动类名：配置 options.driverClass → databaseType 映射 → 子类默认。
     * URL 参数 driverClass 的优先级在 {@link #resolveClass} 里处理。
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

    /**
     * 建立原生句柄；驱动级认证也应在这里完成（数据库在此建 JDBC 连接）。
     * 返回 null 表示该驱动没有原生资源。
     */
    protected abstract Object openNative(Class<?> driverClass, MucpUrl url, Credential credential)
            throws MucpException;

    /** 授权：注入了代理就交给代理（策略优先，兜底回驱动原生），否则直接走原生。 */
    private AuthResult authorizeConnection(Object nativeHandle, Credential credential, MucpUrl url)
            throws MucpException {
        if (authBroker != null) {
            return authBroker.authenticate(this, nativeHandle, credential, url);
        }
        return authorize(nativeHandle, credential, url);
    }

    @Override
    public AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url)
            throws MucpException {
        return authorize(nativeHandle, credential, url);
    }

    /** 驱动原生授权兜底：默认认为建连时已完成认证。 */
    protected AuthResult authorize(Object nativeHandle, Credential credential, MucpUrl url)
            throws MucpException {
        return AuthResult.success("none", null);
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
