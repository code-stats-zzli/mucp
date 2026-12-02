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
 * 数据库内置驱动：JDBC 通用实现。
 *
 * <p>同一 database 连接器下可配置多个本驱动实例（mysql/oracle/postgresql），
 * 各自用 {@code jdbcDriver} + {@code jdbcUrlTemplate} 区分厂商；
 * 这正是"一个数据库连接对应所有数据库驱动类型与类名版本"的落点。</p>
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
        return Arrays.asList("mysql", "mariadb", "postgresql", "oracle", "database");
    }

    @Override
    public List<String> protocols() {
        return Arrays.asList("mysql-wire", "postgresql-wire", "oracle-wire");
    }

    @Override
    public Connection connect(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return new ManagedConnection(connectorType(), endpoint, "mock-jdbc-handle");
        }
        // JDBC 认证发生在建立连接时，此处先返回句柄，凭证在 authenticate 注入
        return new ManagedConnection(connectorType(), endpoint, null);
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return AuthResult.success("password", "tokenref://database/" + connection.id(),
                    Instant.now().plusSeconds(3600).toString());
        }
        String jdbcDriver = config.option("jdbcDriver", "com.mysql.cj.jdbc.Driver");
        try {
            Class.forName(jdbcDriver);
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "JDBC 驱动缺失: " + jdbcDriver, e);
        }
        Endpoint endpoint = connection.endpoint();
        String template = config.option("jdbcUrlTemplate",
                "jdbc:mysql://" + endpoint.getHost() + ":" + endpoint.getPort()
                        + "/?connectTimeout=" + config.getTimeoutMs() + "&useSSL=false");
        String url = template.replace("{host}", endpoint.getHost())
                .replace("{port}", String.valueOf(endpoint.getPort()));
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
