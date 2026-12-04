package com.omni.framework.mucp.connector.database;

import com.omni.framework.mucp.auth.AuthRequest;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.connector.support.AbstractConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.url.MucpUrl;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据库连接器：统一能力层。提供 query 能力与数据库探测；
 * JDBC 连接与授权由 MucpDriver（如 BuiltinDatabaseDriver）负责。
 */
public class DatabaseConnector extends AbstractConnector {

    public DatabaseConnector() {
        super("database-connector");
    }

    @Override
    public String id() {
        return "database-connector";
    }

    @Override
    public ProbeVerdict probe(EndpointFacts facts) throws MucpException {
        // 自述只说"这个端点在我这个域、线路协议是 mysql-wire"；型号沿用解析结果，
        // 不在探测里重复判定（型号由目录 + 横幅证据决定）
        String protocol = facts == null || facts.getProtocol() == null
                ? "mysql-wire" : facts.getProtocol();
        return verdict(systemOf(facts), protocol,
                mock() ? "MySQL 8.0.36 (mock)" : "MySQL wire handshake",
                AbstractConnector.SELF_CONFIDENCE);
    }

    private String systemOf(EndpointFacts facts) {
        return facts == null || facts.getSystemKey() == null ? "unknown" : facts.getSystemKey();
    }

    @Override
    protected String validate(String capability, Map<String, String> params) {
        if ("query".equals(capability)) {
            String sql = params.get("sql");
            if (sql == null || sql.trim().isEmpty()) {
                return "缺少 sql 参数";
            }
        }
        return null;
    }

    @Override
    protected CapabilityInvocation execute(MucpConnection connection, String capability,
                                           Map<String, String> params, AuthRequest request)
            throws MucpException {
        String sql = params.get("sql");
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("sql", sql);
        if (mock()) {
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
    public CapabilityHint describeCapabilities(Endpoint endpoint) throws MucpException {
        return new CapabilityHint("database", id(), manifest().getCapabilityHint());
    }
}
