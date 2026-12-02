# AI 时代统一接入的思考：从 MCP 到 MUCP

> 当 Agent 要真正“动手”，光有工具语义不够——它还必须连得上、认证过、会话在。
> 我提出一个新协议概念 MUCP（Model Unified Connection Protocol），试图补上这一层。

## 一、一个被忽略的问题：Agent 会“想”，但常常“连不上”

这两年 Agent 框架的叙事大多围绕两件事：

1. 模型推理：规划、反思、工具选择；
2. 工具调用：Function Calling、MCP、插件生态。

MCP 很优秀，它统一了“AI 如何发现工具、如何描述参数、如何调用”。但如果你真的让 Agent 去接一个 MySQL、一台 SSH 主机、一个需要登录的内部 Web 系统，你会发现还缺一层东西：

- 这个 IP + 端口背后到底是什么系统？
- 该用哪个连接器/驱动？
- 登录流程怎么走？验证码、Token、二次认证谁来吸收？
- 认证完的会话谁托管？过期了怎么办？
- 连上之后，能力描述怎么交回给 MCP？

这些环节现在靠每个项目自己写一遍探测、登录、试错代码。我把它称为 Agent 接入的**“接入税”**。

**MCP 解决了“能干什么、怎么调”，但没有解决“怎么连上”。**

## 二、JDBC 给我们的启示

想想数据库领域。

在没有 JDBC 之前，程序要连 Oracle 用一套 API，连 MySQL 用另一套，每换一个数据库就改一遍代码。JDBC 做的事是：

- 定义统一的 `Driver` 接口；
- 用 `DriverManager` 按 URL 找驱动；
- 用连接池托管连接。

从此业务代码只面向 `Connection` / `Statement` 编程，不再关心底层线协议。

今天的 Agent 接入处于**“JDBC 之前”**的状态：数据库、SSH、Web、邮箱、FTP、SMB、RDP、MQ……每种系统一套接入逻辑，Agent 每换一个目标就要重新教一遍。

所以一个自然的想法是：**把 JDBC 的模型泛化到所有应用系统接入**。这就是 MUCP 的由来。

## 三、MUCP 是什么

MUCP，Model Unified Connection Protocol，面向 AI 模型与 Agent 的**统一接入控制协议**。

它有三条边界：

> **MUCP 管“连得上、认证过、会话在、能力可移交”；
> MCP 管“能干什么、怎么调”；
> 策略层管“允不允许、审不审计”。**

三层分工如下：

| 层 | 协议 | 职责 |
|---|---|---|
| 能力语义层 | MCP | 工具、资源、参数、调用边界 |
| 接入控制层 | **MUCP** | 系统识别、连接器下载、认证、会话托管 |
| 原生协议层 | HTTP / SSH / MySQL / SMTP | 实际数据交换 |

MUCP 是**应用层协议之上的控制协议**，不替代 HTTP、SSH、MySQL wire protocol。它只做接入控制面，数据面仍由连接器用原生协议完成。

## 四、MUCP 的核心流程

一个完整的接入请求走五步：

```text
接入请求 → 系统信息交流与识别 → 连接器解析下载 → 连接与认证 → 会话托管与能力移交
```

**1）接入请求**
Agent 提供 endpoint、port 和 `credentialRef`。注意是**凭证引用**（如 `vault://prod/mysql_ro`），不是明文密码。明文凭证 MUST NOT 进入 Agent 上下文。

**2）系统信息交流**
Runtime 通过端口指纹、Banner、握手或连接器 probe 能力识别系统，输出 `SystemDescriptor`：系统类型、协议、连接器需求、能力线索、置信度。

**3）连接器解析**
向 Connector Registry 查询连接器清单（只描述能力）。驱动才是实现类：驱动配置自带类名、版本、下载 URL、sha256 与签名，`download` 来源在加载驱动时 MUST 校验后才反射加载。

**4）连接与认证**
连接器实现统一接口：

```text
probe → connect → authenticate → describeCapabilities → close
```

凭证由 Runtime/保险库注入，登录流程被连接器吸收，Agent 不接触密码。

**5）会话托管与能力移交**
认证成功后创建 Session，返回 sessionId 与 capabilitiesEndpoint，MCP Adapter 据此生成 tools/resources 描述。至此 Agent 才真正具备“从知道能干什么，到连上并动手”的完整链路。

## 五、一个真实的工程实证：CodeStats

这不是纸上谈兵。我在自己的开源项目 CodeStats 里，已经把 MUCP 的核心链条跑通了大半：

- **资产发现**：端口扫描、Banner/HTTP/TLS 指纹、本机监听表、预置目标目录树，输出 `PortFinding`（ host/port/serviceType/product/version/banner/confidence/homeUrl/loginUrl）——这正是 `SystemDescriptor` 的现实形态。
- **连接器注册**：`ConnectorFactory` 按 WEB / SSH / DATABASE / MAIL / FTP / SMB / RDP / MQ / CUSTOM 分发到既有存储，密码经 SM4 加密，查询接口只回 `hasPassword`，不回显明文。
- **会话**：Web 连接器登录后取 token 维持会话；SSH 密码只进内存缓存。
- **能力移交**：选择连接器后自动回填首页地址，website analysis / page analysis 用无头浏览器列出 API、参数、multipart 文件字段与响应样本——这就是 `CapabilityHint` 的具体来源。

同时，这个项目本身就是我提出的 **WWAIC（Whole-Week AI Engineering，全周项目 AI 工程）** 的实证：一周、100% AI、从零手写完整 JavaWeb 框架。

MUCP 的想法正是在这个实践里长出来的：当我让 Agent 反复做“扫描 → 判断类型 → 选连接器 → 填凭据 → 测试 → 保存 → 分析”这套动作时，我意识到这不该是每个 Agent 每次都重写的流程，它应该被协议化。

## 六、为什么这需要标准化

有人会问：Connector Registry、Session Manager 这些，各家框架自己实现不行吗？

可以，但会出现三个问题：

1. **重复造轮子**：每个 Agent 框架都写一套探测与登录，生态割裂。
2. **安全边界不一致**：有的把密码塞进 Agent 上下文，有的落盘明文——凭证泄露风险参差不齐。
3. **能力不可迁移**：一个项目里的连接器，另一个项目用不了。

标准化的价值在于：连接器生态可以像 JDBC 驱动一样被复用；凭证安全有统一基线；能力可以从 MUCP 平滑移交给 MCP。

## 七、争议与开放问题

MUCP 目前是 Draft 1.0，不少地方仍在讨论：

- **传输绑定**：HTTPS / gRPC / 本地 IPC 各有场景，规范是否该强推一种？目前选择不强制。
- **凭证 URI 方案**：`vault://` 的命名与解析如何统一？需要和现有 KMS 生态对齐。
- **黑盒系统**：不是所有系统都能自动识别，规范规定 MUST 支持人工指定连接器——这算不算“妥协”？我倾向于认为这是务实。
- **与策略层的边界**：MUCP 明确不定义权限、审批、审计，避免变成另一个 IAM。但真实企业落地时，MUCP Runtime 与策略网关的交互协议还需要细化。
- **是否会被误用做内网扫描**：探测能力必须受策略层约束，这是安全设计的重点。

这些问题欢迎在 Gitee 仓库提 Issue。规范的价值在于被批评和被实现，而不是被供奉。

## 八、写在最后

JDBC 让程序不再关心“怎么连数据库”；我希望 MUCP 让 Agent 不再关心“怎么连系统”。

MCP 让 Agent 知道“能干什么”，MUCP 让 Agent 真正“连得上并动手”。两层合起来，才是从思考到行动的完整链路。

如果你也在做 Agent 接入异构系统的工作，欢迎一起完善 MUCP：

- 规范仓库：[MUCP Draft 1.0](README.md)
- 实证项目：[CodeStats on Gitee](https://gitee.com/zhouzuoli/code-stats.git)
- 概念背景：[WWAIC 全周项目 AI 工程](doc/Week-Whole%20AI%20Coding.md)

> 本文为个人提出的概念协议草案（Draft 1.0），欢迎理性讨论与工程验证。

#CSDN #AI Agent #MCP #协议设计 #统一接入 #架构设计
