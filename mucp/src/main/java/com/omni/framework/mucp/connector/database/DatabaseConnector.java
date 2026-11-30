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
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.probe.PortFingerprint;
import com.omni.framework.mucp.util.Ids;

import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    public CapabilityInvocation invoke(Connection connection, String capability,
                                       Map<String, String> params, ConnectorConfig config) throws MucpException {
        if (!"query".equals(capability)) {
            return super.invoke(connection, capability, params, config);
        }
        String sql = params.get("sql");
        if (sql == null || sql.trim().isEmpty()) {
            return CapabilityInvocation.fail(capability, "缺少 sql 参数");
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("sql", sql);
        if (config.isMock()) {
            Map<String, Object> row1 = new LinkedHashMap<String, Object>();
            row1.put("id", 1);
            row1.put("name", "alice");
            Map<String, Object> row2 = new LinkedHashMap<String, Object>();
            row2.put("id", 2);
            row2.put("name", "bob");
            List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
            rows.add(row1);
            rows.add(row2);
            data.put("rows", rows);
            data.put("rowCount", rows.size());
            data.put("mock", true);
            return CapabilityInvocation.ok(capability, data);
        }
        java.sql.Connection jdbc = (java.sql.Connection) connection.nativeHandle();
        if (jdbc == null) {
            return CapabilityInvocation.fail(capability, "数据库连接未建立");
        }
        Statement statement = null;
        ResultSet rs = null;
        try {
            statement = jdbc.createStatement();
            rs = statement.executeQuery(sql);
            ResultSetMetaData meta = rs.getMetaData();
            int columns = meta.getColumnCount();
            List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
            while (rs.next() && rows.size() < 100) {
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                for (int i = 1; i <= columns; i++) {
                    row.put(meta.getColumnLabel(i), rs.getObject(i));
                }
                rows.add(row);
            }
            data.put("rows", rows);
            data.put("rowCount", rows.size());
            data.put("mock", false);
            return CapabilityInvocation.ok(capability, data);
        } catch (SQLException e) {
            return CapabilityInvocation.fail(capability, "SQL 执行失败: " + e.getMessage());
        } finally {
            try {
                if (rs != null) {
                    rs.close();
                }
                if (statement != null) {
                    statement.close();
                }
            } catch (SQLException ignored) {
                // 幂等关闭
            }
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
