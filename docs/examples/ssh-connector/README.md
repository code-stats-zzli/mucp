# SSH Connector 示例

## probe(endpoint)

SSH Banner 形如 `SSH-2.0-OpenSSH_8.9p1`，可直接识别协议与版本：

```text
systemType = ssh
protocol   = ssh
product    = OpenSSH
version    = 8.9p1
confidence = 90
```

## connect(config)

建立 TCP 到 22 端口的连接，设置 `StrictHostKeyChecking` 与超时参数；不接收密码字段。

## authenticate(connection, credentialRef)

支持两类凭证引用：

- `vault://prod/ssh_password` → 用户名 + 密码
- `vault://prod/ssh_key_01` → 用户名 + 私钥

凭证由 Runtime 注入；连接器 **MUST NOT** 打印或回传私钥/密码。CodeStats 的 `JschSshClient.testConnection()` 是可参考的实现：密码仅内存缓存，不落盘。

## describeCapabilities(connection)

返回 `["exec", "upload", "download", "readFile"]`。`exec`、`rm`、`sudo` 属高危操作，能力移交时 **SHOULD** 标注，由策略层审批。

## close(connection)

断开 Session 与底层 TCP 连接；幂等。
