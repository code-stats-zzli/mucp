# MySQL Connector 示例

演示 MUCP Connector Interface 的最小实现骨架。

## probe(endpoint)

- 用 TCP 连通 + MySQL 握手包识别 3306/3307。
- 提取 `product=MySQL`、`version=8.0.36`、`protocol=mysql-wire`。
- 返回 `SystemDescriptor(systemType=mysql, connector=mysql-connector, confidence=95)`。
- 无法从握手提取时 `confidence` 降到 40，并允许人工指定。

## connect(config)

```java
public Connection connect(ConnectorConfig config) {
    String url = "jdbc:mysql://" + config.host() + ":" + config.port()
            + "/" + config.get("database", "") + "?useSSL=false";
    return DriverManager.getConnection(url, config.runtimeProperties());
}
```

注意：`config` 不含明文密码；Runtime 通过 `credentialRef` 在 `authenticate()` 阶段注入。

## authenticate(connection, credentialRef)

```java
public AuthResult authenticate(Connection conn, CredentialRef ref) {
    Credentials c = vault.resolve(ref);      // Runtime 注入，连接器不接触 Agent 上下文
    ((java.sql.Connection) conn).setClientInfo("user", c.username());
    // 实际驱动需要重建连接，此处示意凭证注入与校验
    return AuthResult.ok(ref, Duration.ofHours(2));
}
```

## describeCapabilities(connection)

返回 `["query", "listTables", "describeTable", "explain"]`；`dropTable` 等高危操作不进入 hint，由策略层单独审批。

## close(connection)

关闭 JDBC 连接；实现为幂等。

## 错误映射

| 场景 | MUCP 错误码 |
|---|---|
| 端口不通 | `MUCP_EP_NOT_REACHABLE` |
| 握手非 MySQL | `MUCP_PROTOCOL_UNKNOWN` |
| 账号/密码错误 | `MUCP_AUTH_FAILED` |
| 会话超时 | `MUCP_SESSION_EXPIRED` |
