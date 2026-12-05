package com.omni.framework.mucp.driver.builtin;

import com.omni.framework.mucp.auth.AuthMode;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.sql.SQLException;
import java.util.Properties;

/**
 * 数据库统一驱动：JDBC 通用实现。
 *
 * <p>同一条驱动服务所有数据库型号：URL 的参数段给出 JDBC 驱动类名，
 * 系统类型决定默认 URL 模板；建连即认证，返回的连接就是完整可用的。</p>
 */
@MucpDriverBinding(id = "database-driver", connector = "database-connector", defaultDriver = true)
public class BuiltinDatabaseDriver extends AbstractDriver {

    @Override
    public String id() {
        return "database-driver";
    }

    @Override
    public String connectorType() {
        return "database-connector";
    }

    /** JDBC 建连即完成认证：授权步骤按 EMBEDDED 只登记，不再执行登录。 */
    @Override
    protected AuthMode authMode() {
        return AuthMode.EMBEDDED;
    }

    /** 从 URL 的 system 推导 JDBC 驱动类：型号版本段在 facts 里落到了 system。 */
    private Class<?> driverClassFor(MucpUrl url) throws MucpException {
        String type = url == null ? null : url.getSystemType();
        String className = type == null ? null : databaseDriverClass(type);
        if (className == null) { return null; }
        try {
            return Class.forName(className, true, Thread.currentThread().getContextClassLoader());
        } catch (ClassNotFoundException e) {
            throw new MucpException(com.omni.framework.mucp.error.MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "JDBC 驱动类未找到: " + className, e);
        }
    }

    @Override
    protected Object openNative(Class<?> driverClass, MucpUrl url, Credential credential)
            throws MucpException {
        if (runtime().isMock()) {
            return "mock-jdbc-handle";
        }
        if (driverClass == null) {
            driverClass = driverClassFor(url);
        }
        return connectJdbc(driverClass, url, credential);
    }

    private Object connectJdbc(Class<?> driverClass, MucpUrl url, Credential credential)
            throws MucpException {
        String jdbcUrl = prop(url, "jdbcUrl", defaultJdbcUrl(url));
        Properties info = new Properties();
        if (credential != null && credential.getUsername() != null) {
            info.setProperty("user", credential.getUsername());
        }
        if (credential != null && credential.getSecret() != null) {
            info.setProperty("password", credential.getSecret());
        }
        try {
            // 有驱动类就直接用它建连：DriverManager 受调用方类加载器限制，
            // 下载来的驱动（URLClassLoader）在它看来不可见。
            java.sql.Connection connection = driverClass == null
                    ? java.sql.DriverManager.getConnection(jdbcUrl, info)
                    : ((java.sql.Driver) driverClass.getDeclaredConstructor().newInstance())
                            .connect(jdbcUrl, info);
            if (connection == null) {
                throw new SQLException("驱动 " + (driverClass == null ? "DriverManager" : driverClass.getName())
                        + " 未接受该 URL");
            }
            return connection;
        } catch (SQLException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "数据库连接失败: " + url.getHost() + ":" + url.getPort()
                            + "（jdbcUrl=" + jdbcUrl + "，cause=" + e.getMessage() + "）", e);
        } catch (ReflectiveOperationException e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "JDBC 驱动实例化失败: " + driverClass.getName(), e);
        }
    }

    /** 依据系统类型生成默认 JDBC URL；未指定时按 mysql 兼容。 */
    private String defaultJdbcUrl(MucpUrl url) {
        String type = url.getSystemType();
        if (type == null || type.trim().isEmpty()) {
            type = "mysql";
        }
        String host = url.getHost();
        int port = url.getPort() == null ? 3306 : url.getPort();
        String database = url.getPath() == null || url.getPath().trim().isEmpty() ? "mucp" : url.getPath();
        String normalized = type.toLowerCase();
        if ("postgresql".equals(normalized) || "pg".equals(normalized)) {
            return "jdbc:postgresql://" + host + ":" + port + "/" + database;
        }
        if ("oracle".equals(normalized)) {
            return "jdbc:oracle:thin:@" + host + ":" + port + ":orcl";
        }
        if ("sqlserver".equals(normalized) || "mssql".equals(normalized)) {
            return "jdbc:sqlserver://" + host + ":" + port + ";databaseName=" + database;
        }
        return "jdbc:mysql://" + host + ":" + port + "/" + database
                + "?connectTimeout=" + runtime().getRequestTimeoutMs() + "&useSSL=false";
    }

    @Override
    protected void closeNative(Object nativeHandle) {
        if (nativeHandle instanceof java.sql.Connection) {
            try {
                ((java.sql.Connection) nativeHandle).close();
            } catch (SQLException ignored) {
                // 幂等关闭
            }
        }
    }
}
