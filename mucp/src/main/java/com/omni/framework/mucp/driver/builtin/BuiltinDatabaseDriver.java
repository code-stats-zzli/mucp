package com.omni.framework.mucp.driver.builtin;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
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

/**
 * 数据库统一驱动：JDBC 通用实现。
 *
 * <p>同一条驱动服务所有数据库型号：型号的版本段给出 JDBC 驱动类名，
 * {@code databaseType} 决定默认 URL 模板；流程与 web/ssh/mail 完全一致。</p>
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
