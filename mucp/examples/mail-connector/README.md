# Mail Connector 示例

## probe(endpoint)

依据端口与 Banner 识别：

| 端口 | 协议 | Banner 线索 |
|---|---|---|
| 25 / 465 / 587 | smtp | `220 ... ESMTP` |
| 143 / 993 | imap | `* OK [CAPABILITY ...]` |
| 110 / 995 | pop3 | `+OK ...` |

输出 `SystemDescriptor(systemType=mail, protocol=imap/smtp, product, version)`。

## connect(config)

按协议建立 TLS/明文连接，设置超时与 socket factory；不接收明文密码字段。

## authenticate(connection, credentialRef)

凭证引用示例：`vault://prod/mail_bot`。连接器从 Runtime 注入的凭证对象读取用户名/授权码，执行 LOGIN / AUTH。QQ、163 邮箱通常使用授权码而非账号密码。

## describeCapabilities(connection)

`["listFolders", "listMessages", "readMessage", "search", "sendMessage"]`。`sendMessage` 与 `deleteMessage` 标为高危，SHOULD 经策略层审批。

## close(connection)

关闭 IMAP folder/store 与 SMTP transport；幂等。

## CodeStats 映射

CodeStats 中 MAIL 类型通过 `ServiceConnectorRecord` 保存，密码经 `CryptoKeyStore.sm4Encrypt()` 加密，接口只返回 `hasPassword` 标记——与 MUCP 凭证安全要求一致。
