package com.omni.framework.mucp.driver.support;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Properties;

/**
 * 抽象驱动基类：四类驱动共享同一条流程，只留三个钩子。
 *
 * <pre>
 *   load()      → Class.forName（结果缓存，LOAD_DRIVER 预热后 connect 直接复用）
 *   connect()   → openNative()   子类建原生句柄（含驱动原生认证）
 *   authenticate() → authorize() 子类补充授权，默认视为已成功
 *   close()     → closeNative()
 * </pre>
 *
 * <p>驱动类名来源优先级：运行时 {@code props["driverClass"]}（型号版本段给出）
 * 或 URL 参数 {@code driverClass} &gt; 配置侧 options.driverClass &gt; databaseType 映射 &gt;
 * 子类默认。大类驱动本身没有版本概念。</p>
 */
public abstract class AbstractDriver implements MucpDriver {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractDriver.class);

    /** 配置侧覆盖（可为 null，表示完全使用代码侧声明）。 */
    protected MucpCatalog.Driver spec;

    /** LOAD_DRIVER 的产物：类加载只做一次，建连复用同一个 Class。 */
    private volatile Class<?> loadedClass;

    protected AbstractDriver() {
    }

    @Override
    public void configure(MucpCatalog.Driver spec) {
        if (spec != null) {
            this.spec = spec;
        }
    }

    @Override
    public Class<?> load() throws MucpException {
        Class<?> cached = loadedClass;
        if (cached != null) {
            return cached;
        }
        String className = resolveDriverClassName(null);
        if (className == null || className.trim().isEmpty()) {
            LOG.debug("driver {} needs no external class", id());
            return null;
        }
        String target = className.trim();
        Class<?> loaded = loadQuietly(target, getClass().getClassLoader());
        if (loaded == null) {
            loaded = loadQuietly(target, Thread.currentThread().getContextClassLoader());
        }
        if (loaded == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "底层驱动类加载失败: " + target + "（驱动 " + id() + "）");
        }
        loadedClass = loaded;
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
     * 解析驱动类名：运行时 props / URL 参数 → 配置 options.driverClass →
     * databaseType 映射 → 子类默认。
     */
    protected String resolveDriverClassName(Properties props) {
        String runtime = props == null ? null : props.getProperty("driverClass");
        if (runtime != null && !runtime.trim().isEmpty()) {
            return runtime;
        }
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

    @Override
    public Object connect(MucpUrl url, Properties props, Credential credential) throws MucpException {
        String runtimeClass = props == null ? null : props.getProperty("driverClass");
        if (runtimeClass == null || runtimeClass.trim().isEmpty()) {
            runtimeClass = url.param("driverClass");
        }
        Class<?> driverClass = load();
        if (runtimeClass != null && !runtimeClass.trim().isEmpty()
                && (driverClass == null || !driverClass.getName().equals(runtimeClass.trim()))) {
            driverClass = loadClass(runtimeClass.trim());
            loadedClass = driverClass;
        }
        return openNative(driverClass, url, props, credential);
    }

    private Class<?> loadClass(String className) throws MucpException {
        Class<?> loaded = loadQuietly(className, getClass().getClassLoader());
        if (loaded == null) {
            loaded = loadQuietly(className, Thread.currentThread().getContextClassLoader());
        }
        if (loaded == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "型号版本段指定的驱动类加载失败: " + className);
        }
        return loaded;
    }

    /**
     * 建立原生句柄；驱动级认证也应在这里完成（数据库在此建 JDBC 连接）。
     * 返回 null 表示该驱动没有原生资源。
     */
    protected abstract Object openNative(Class<?> driverClass, MucpUrl url, Properties props,
                                         Credential credential) throws MucpException;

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

    /** 运行时开关由驱动器注入，驱动自己解析，不额外接收配置对象。 */
    protected static boolean isMock(Properties props) {
        return props != null && "true".equalsIgnoreCase(props.getProperty("mock"));
    }

    protected static int timeout(Properties props) {
        String value = props == null ? null : props.getProperty("timeoutMs");
        if (value == null || value.trim().isEmpty()) {
            return 5000;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 5000;
        }
    }

    protected static String prop(Properties props, String key, String defaultValue) {
        String value = props == null ? null : props.getProperty(key);
        return value == null || value.trim().isEmpty() ? defaultValue : value;
    }
}
