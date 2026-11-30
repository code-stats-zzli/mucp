package com.omni.framework.mucp.connector.database;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.AbstractConnector;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.probe.PortFingerprint;
import com.omni.framework.mucp.util.Ids;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;

/** 数据库连接器：JDBC 接入 MySQL/MariaDB；凭证只在 authenticate 阶段使用。 */
public class DatabaseConnector extends AbstractConnector {

    public DatabaseConnector() {
        super("database-connector");
    }

    @Override
    public String id() {
        return "database-connector";
    }

    @Override
    public SystemDescriptor probe(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        return mockDescriptor("mysql", "mysql-wire",
                config.isMock() ? "MySQL 8.0.36 (mock)" : "MySQL wire handshake",
                PortFingerprint.confidence(endpoint.getPort()));
    }

    @Override
    public Connection connect(Endpoint endpoint, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return new ManagedConnection(id(), endpoint, "mock-jdbc-handle");
        }
        // JDBC 认证发生在建立连接时，此处先返回句柄，凭证在 authenticate 注入
        return new ManagedConnection(id(), endpoint, null);
    }

    @Override
    public AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) throws MucpException {
        if (config.isMock()) {
            return AuthResult.success("password",
                    "tokenref://database/" + connection.id(),
                    Instant.now().plusSeconds(3600).toString());
        }
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "MySQL 驱动缺失，请为真实模式引入 com.mysql:mysql-connector-j", e);
        }
        Endpoint endpoint = connection.endpoint();
        String url = config.option("jdbcUrl",
                "jdbc:mysql://" + endpoint.getHost() + ":" + endpoint.getPort()
                        + "/?connectTimeout=" + config.getTimeoutMs() + "&useSSL=false");
        try {
            java.sql.Connection jdbc = DriverManager.getConnection(url,
                    credential.getUsername(), credential.getSecret());
            ManagedConnection managed = (ManagedConnection) connection;
            managed.setNativeHandle(jdbc);
            return AuthResult.success("password",
                    "sessionref://database/" + connection.id(),
                    Instant.now().plusSeconds(1800).toString());
        } catch (SQLException e) {
            throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                    "数据库认证失败: " + endpoint, e);
        }
    }

    @Override
    public CapabilityHint describeCapabilities(Connection connection) throws MucpException {
        return new CapabilityHint("mysql", id(), manifest().getCapabilityHint());
    }

    @Override
    protected void closeNative(Object handle) {
        if (handle instanceof java.sql.Connection) {
            try {
                ((java.sql.Connection) handle).close();
            } catch (SQLException ignored) {
                // 幂等关闭：重复关闭不再抛出异常
            }
        }
    }
}
