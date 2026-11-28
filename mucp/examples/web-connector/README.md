# Web Connector 示例

## probe(endpoint)

- 请求首页，跟踪跳转，提取标题、首页地址、登录入口；
- 识别是否为 SPA、是否依赖 JS 渲染；
- 输出 `SystemDescriptor(systemType=web, homeUrl, loginUrl, needsCredential)`。

CodeStats 的 `BannerProbe` 已经实现了首页/登录地址探测与 `needsCredential` 判定，可直接映射。

## connect(config)

建立 BrowserContext（Playwright）或 HTTP Client，注入 Cookie / Header。禁止把凭证写入 URL 查询串。

## authenticate(connection, credentialRef)

流程：

1. 从保险库解析凭证；
2. 打开 `loginUrl`，填写表单并提交；
3. 成功后提取 Cookie / Token，绑定到 Session；
4. 认证失败返回 `MUCP_AUTH_REQUIRED`（需补充信息）或 `MUCP_AUTH_FAILED`（凭证错误）。

CodeStats 的 `WebConnectorService.test()` 即这一模式：匿名可达则直接成功，发现登录入口才要求凭据并回灌 `needCredentials`。

## describeCapabilities(connection)

页面分析能力线索：`fetchPage`、`listApi`、`inspectParams`、`upload`、`download`。CodeStats 的 `PageAnalysisService` 已能通过无头浏览器列出 API、参数、multipart 文件字段与响应样本，是 `CapabilityHint` 的具体来源。

## close(connection)

关闭 BrowserContext / HTTP 连接池，清理临时文件。
