package com.omni.framework.mucp.driver.support;

import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

/**
 * 抽象驱动基类：四类驱动共享同一套流程，只有底层驱动类名不同。
 *
 * <p>流程：{@link #load()} 加载 {@code driverClass} → {@link #openConnection}
 * 建立原生连接 → 子类 {@code authenticate} 注入凭证。</p>
 *
 * <p>驱动类名来源优先级：运行时 {@code ConnectorConfig.option("driverClass")}
 * （由型号的版本段给出）&gt; 配置侧 options.driverClass &gt; databaseType 映射 &gt;
 * 子类默认。大类驱动本身没有版本概念。</p>
 */
public abstract class AbstractDriver implements MucpDriver {

    /** 配置侧覆盖（可为 null，表示完全使用代码侧声明）。 */
    protected MucpCatalog.Driver spec;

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

    /** 解析驱动类名：配置 options.driverClass → databaseType 映射 → 子类默认。 */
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

    /** 用加载好的驱动类建立原生连接。 */
    protected abstract Connection openConnection(Class<?> driverClass,
                                                 com.omni.framework.mucp.message.Endpoint endpoint,
                                                 com.omni.framework.mucp.connector.ConnectorConfig config)
            throws MucpException;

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
                        "型号版本段指定的驱动类加载失败: " + runtimeClass + "（驱动 " + id() + "）", e);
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
