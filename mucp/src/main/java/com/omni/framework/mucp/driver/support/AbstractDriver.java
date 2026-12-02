package com.omni.framework.mucp.driver.support;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

/**
 * 抽象驱动基类：四类驱动共享同一套流程，只有驱动类名（driverClass）不同，能力不变。
 *
 * <p>统一流程（模板方法）：
 * <ol>
 *   <li>{@link #load()} — Class.forName 加载 {@code driverClass} 指定的底层驱动类；</li>
 *   <li>{@link #openConnection(Class, com.omni.framework.mucp.message.Endpoint, com.omni.framework.mucp.connector.ConnectorConfig)}
 *       — 用加载好的类建立原生连接；</li>
 *   <li>子类 {@code authenticate} — 注入凭证完成授权。</li>
 * </ol>
 *
 * <p>驱动类名来源优先级：配置 {@code driverClass} &gt; {@code databaseType} 映射 &gt;
 * 子类 {@link #defaultDriverClass()}。没写类名采用子类默认；数据库子类默认返回 null，
 * 由配置校验强制要求指定 className 或 databaseType。</p>
 */
public abstract class AbstractDriver implements MucpDriver {

    protected RuntimeConfig.DriverConfig config = new RuntimeConfig.DriverConfig();

    protected AbstractDriver() {
    }

    /** 注册表加载配置后注入；测试直接 new 的驱动保持内置默认。 */
    @Override
    public void configure(RuntimeConfig.DriverConfig config) {
        if (config != null) {
            this.config = config;
        }
    }

    /** 基础方法一：Class.forName 加载底层驱动类；无外部类时返回 null。 */
    @Override
    public Class<?> load() throws MucpException {
        String className = resolveDriverClassName();
        if (className == null || className.trim().isEmpty()) {
            return null;
        }
        try {
            return Class.forName(className.trim(), true, Thread.currentThread().getContextClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "底层驱动类加载失败: " + className + "（驱动 " + id() + "）", e);
        }
    }

    /** 解析驱动类名：配置 className 优先 → databaseType 映射 → 子类默认。 */
    protected String resolveDriverClassName() {
        String configured = config.getDriverClass();
        if (configured != null && !configured.trim().isEmpty()) {
            return configured;
        }
        String dbType = config.getDatabaseType();
        if (dbType != null && !dbType.trim().isEmpty()) {
            String mapped = databaseDriverClass(dbType);
            if (mapped != null) {
                return mapped;
            }
        }
        return defaultDriverClass();
    }

    /** 数据库类型 → 默认 JDBC 驱动类名。四类驱动共用同一映射。 */
    public static String databaseDriverClass(String databaseType) {
        if (databaseType == null) {
            return null;
        }
        String type = databaseType.trim().toLowerCase();
        if ("mysql".equals(type) || "mariadb".equals(type)) {
            return "com.mysql.cj.jdbc.Driver";
        }
        if ("postgresql".equals(type) || "pg".equals(type)) {
            return "org.postgresql.Driver";
        }
        if ("oracle".equals(type)) {
            return "oracle.jdbc.OracleDriver";
        }
        if ("sqlserver".equals(type) || "mssql".equals(type)) {
            return "com.microsoft.sqlserver.jdbc.SQLServerDriver";
        }
        return null;
    }

    /** 子类默认驱动类名；返回 null 表示无需加载外部类（如 Web 用 JDK HttpURLConnection）。 */
    protected String defaultDriverClass() {
        return null;
    }

    /** 基础方法二：用加载好的驱动类建立原生连接。mock 模式子类仍返回占位句柄。 */
    protected abstract Connection openConnection(Class<?> driverClass,
                                                 com.omni.framework.mucp.message.Endpoint endpoint,
                                                 com.omni.framework.mucp.connector.ConnectorConfig config)
            throws MucpException;

    /**
     * 遵循统一流程：先加载小类驱动类，再获取连接。
     *
     * <p>大类驱动只定义"取连接行为"，被加载的是小类驱动类。类名来源优先级：
     * 运行时 ConnectorConfig.option("driverClass")（端点小类档案注入） &gt;
     * 驱动自身配置 &gt; databaseType 映射 &gt; 子类默认。这样同一大类驱动
     * 在不同小类端点上能加载不同的底层类，而用户无需重复写类名。</p>
     */
    @Override
    public Connection getConnection(com.omni.framework.mucp.message.Endpoint endpoint,
                                    com.omni.framework.mucp.connector.ConnectorConfig config) throws MucpException {
        Class<?> driverClass = load();
        String runtimeClass = config == null ? null : config.option("driverClass");
        if (runtimeClass != null && !runtimeClass.trim().isEmpty()
                && (driverClass == null || !driverClass.getName().equals(runtimeClass.trim()))) {
            try {
                driverClass = Class.forName(runtimeClass.trim(), true,
                        Thread.currentThread().getContextClassLoader());
            } catch (ClassNotFoundException | LinkageError e) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "小类驱动类加载失败: " + runtimeClass + "（大类驱动 " + id() + "）", e);
            }
        }
        return openConnection(driverClass, endpoint, config);
    }

    @Override
    public void close(Connection connection) {
        if (!(connection instanceof ManagedConnection)) {
            return;
        }
        ManagedConnection managed = (ManagedConnection) connection;
        if (!managed.isOpen()) {
            return;
        }
        try {
            closeNative(managed.detachNativeHandle());
        } finally {
            managed.markClosed();
        }
    }

    /** 释放驱动创建的原生资源；无原生资源时留空。 */
    protected abstract void closeNative(Object handle);
}
