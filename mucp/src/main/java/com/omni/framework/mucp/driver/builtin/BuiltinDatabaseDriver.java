package com.omni.framework.mucp.driver.builtin;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.Endpoint;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * 数据库统一驱动：JDBC 通用实现。
 *
 * <p>同一个 database-connector 下可挂多个本驱动实例（mysql/oracle/postgresql…），
 * 各自用 driverClass + version 区分身份、用 databaseType 决定默认类名与 URL 模板。
 * 流程与 web/ssh/mail 驱动完全一致：load() → getConnection() → authenticate()，
 * 只有驱动类名不同，能力（query 等）由连接器统一提供。</p>
 */
public class BuiltinDatabaseDriver extends AbstractDriver {

    @Override
    public String id() {
        return "database-driver";
    }

    @Override
    public String connectorType() {
        return "database-connector";
    }

    @Override
    public String version() {
        return "1.0.0";
    }

    @Override
    public List<String> systemTypes() {
        return com.omni.framework.mucp.probe.SystemTypeFamily.systemTypesOf(
                com.omni.framework.mucp.probe.SystemTypeFamily.DATABASE);
    }

    @Override
    public List<String> protocols() {
        return Arrays.asList("jdbc", "mysql-wire", "postgresql-wire", "oracle-wire");
    }

    @Override
    protected Connection openConnection(Class<?> driverClass, Endpoint endpoint, ConnectorConfig config)
            throws MucpException {
        if (config.isMock()) {
            return new ManagedConnection(connectorType(), endpoint, "mock-jdbc-handle");
        }
        // 真实模式：驱动类已由 load() 通过 Class.forName 加载注册，此处建立空柄，凭证在 authenticate 注入
        return new ManagedConnection(connectorType(), endpoint, null);
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config)
            throws MucpException {
        if (config.isMock()) {
            return AuthResult.success("password", "tokenref://database/" + connection.id(),
                    Instant.now().plusSeconds(3600).toString());
        }
        Endpoint endpoint = connection.endpoint();
        String url = config.option("jdbcUrlTemplate", defaultJdbcUrl(config, endpoint));
        try {
            java.sql.Connection jdbc = DriverManager.getConnection(url,
                    credential.getUsername(), credential.getSecret());
            ((ManagedConnection) connection).setNativeHandle(jdbc);
            return AuthResult.success("password", "sessionref://database/" + connection.id(),
                    Instant.now().plusSeconds(1800).toString());
        } catch (SQLException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "数据库认证失败: " + endpoint, e);
        }
    }

    /** 依据 databaseType 生成默认 JDBC URL；未指定时按 mysql 兼容。 */
    private String defaultJdbcUrl(ConnectorConfig config, Endpoint endpoint) {
        String type = config.getOptions().get("databaseType");
        if (type == null || type.trim().isEmpty()) {
            type = config.option("systemType", "mysql");
        }
        String host = endpoint.getHost();
        int port = endpoint.getPort();
        String normalized = type.toLowerCase();
        if ("postgresql".equals(normalized) || "pg".equals(normalized)) {
            return "jdbc:postgresql://" + host + ":" + port + "/mucp";
        }
        if ("oracle".equals(normalized)) {
            return "jdbc:oracle:thin:@" + host + ":" + port + ":orcl";
        }
        if ("sqlserver".equals(normalized) || "mssql".equals(normalized)) {
            return "jdbc:sqlserver://" + host + ":" + port + ";databaseName=mucp";
        }
        return "jdbc:mysql://" + host + ":" + port
                + "/?connectTimeout=" + config.getTimeoutMs() + "&useSSL=false";
    }

    @Override
    protected void closeNative(Object handle) {
        if (handle instanceof java.sql.Connection) {
            try {
                ((java.sql.Connection) handle).close();
            } catch (SQLException ignored) {
                // 幂等关闭
            }
        }
    }
}
