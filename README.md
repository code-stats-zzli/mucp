# mucp

#### 介绍
# MUCP — Model Unified Connection Protocol

> 面向 AI Agent / 模型运行时的**统一接入控制协议**。
>
> 解决“Agent 如何连上异构系统、如何完成认证、如何保持会话、如何把能力交给 MCP”的问题。

- 状态：**Draft 1.0 / 征求意见稿**
- 提出者：zhouzuoli
- 实证项目：[CodeStats](https://gitee.com/zhouzuoli/code-stats.git)（WWAIC 全周项目 AI 工程实证）
- 关键词：RFC 2119 的 MUST / MUST NOT / SHOULD / SHOULD NOT / MAY

---

## 一句话定位

> **MUCP 管“连得上、认证过、会话在、能力可移交”；MCP 管“能干什么、怎么调”；策略层管“允不允许、审不审计”。**

MUCP 运行在应用层协议**之上**，不替代 HTTP / SSH / MySQL wire / SMTP 等原生协议，而是把它们纳入统一的接入控制面。

## 为什么需要 MUCP

MCP 定义了 AI 如何发现与调用工具，但没有定义：

- AI 如何**识别**一个未知端点背后是什么系统；
- 如何**找到并下载**对应连接器；
- 如何**吸收登录/认证**这套繁琐流程；
- 如何**托管已认证会话**，再把能力入口安全交给 MCP。

结果是每接一个系统都要重新写一遍探测、登录、试错逻辑——这就是 Agent 接入的“接入税”。

MUCP 把这层能力协议化：接入从一次性人工动作，变成可复用的基础设施。

## 三层分工

| 层 | 协议 | 职责 |
|---|---|---|
| 能力语义层 | **MCP** | 描述工具、资源、参数、调用边界 |
| 接入控制层 | **MUCP** | 系统信息交流、协议识别、连接器下载、认证、会话托管 |
| 原生协议层 | HTTP / SSH / MySQL / SMTP … | 实际数据交换 |

## 核心抽象

```text
Agent / Model
   │
   ▼
MCP Layer        ── 能力语义
   │
   ▼
MUCP Runtime     ── Probe / Descriptor / Connector Resolver / Auth Broker / Session Manager
   │
   ▼
Connectors       ── MySQL / SSH / HTTP / SMTP ...（实现 MUCP Connector Interface）
   │
   ▼
Target Systems   ── 原生应用层协议
```

## 仓库结构

仓库根是 **Java 参考实现工作目录**（Maven 工程），`mucp/` 是**协议规范文档目录**。

```text
./                              # 工作目录：com.omni.framework:mucp:1.0.0（Java 8）
  pom.xml                       # Maven 构建配置
  src/main/java/                # Runtime 六层 + 四类连接器实现
  src/main/resources/           # manifest / SPI 注册 / 默认配置
  src/test/java/                # 单元测试
  config/mucp-test.yml.example  # 真实账号配置模板（凭证不入库）
  target/                       # 构建产物（jar）

mucp/                           # 协议规范文档目录
  README.md
  docs/
    SPEC-MUCP.md              # 正式规范（核心）
    architecture.md           # 架构说明
    connector-interface.md    # 连接器接口契约
    security.md               # 安全与治理边界
    code-stats-case.md        # CodeStats 实证映射
  schemas/
    mucp-message.schema.json  # 消息信封
    connector-manifest.schema.json
  examples/
    mysql-connector/          # manifest + descriptor + 伪代码
    ssh-connector/
    web-connector/
    mail-connector/
```

## 快速使用

### 直接运行（mock 全流程，无需账号）

```bash
java -jar target/mucp-1.0.0-exec.jar --brief
```

每个端点依次输出 `PROBE / RESOLVE / VERIFY / AUTH / SESSION / HANDOFF / INVOKE`。
其中 `INVOKE` 是用已认证会话真正执行一次能力后的返回数据。

### 作为 jar 依赖

```xml
<dependency>
  <groupId>com.omni.framework</groupId>
  <artifactId>mucp</artifactId>
  <version>1.0.0</version>
</dependency>
```

### Java API：连接后执行能力

```java
RuntimeConfig config = YamlConfigLoader.loadFromClasspath("mucp-default.yml");
MucpRuntime runtime = MucpRuntime.create(config);

MucpResult result = runtime.connect(new ConnectRequest(
        "github.com", 443, "vault://test/github", "web-connector"));
String sessionId = result.getSession().getSessionId();

Map<String, String> params = new LinkedHashMap<String, String>();
params.put("url", "https://github.com/login");
CapabilityInvocation invocation = runtime.invoke(sessionId, "fetchPage", params);
System.out.println(invocation.getData());   // 真正的能力执行结果

runtime.closeAll();
```

### 能力对照

| 连接器 | 能力名 | 主要参数 | 真实模式行为 |
|---|---|---|---|
| web-connector | `fetchPage` | `url` | HTTP GET，沿用登录后的 Cookie，返回状态码与正文片段 |
| database-connector | `query` | `sql` | JDBC 执行查询，返回列名与行数据 |
| ssh-connector | `exec` | `command` | JSch 执行命令，返回 stdout/stderr/exitCode |
| mail-connector | `listMessages` | `folder`、`limit` | IMAP 读取邮件，返回发件人/主题/日期 |

新增连接器只需实现 `MucpConnector`（含 `invoke` 方法）并在 `META-INF/services` 登记。

## 与 JDBC 的类比

JDBC 统一了数据库驱动模型：Driver 接口、DriverManager、连接池。
MUCP 把同一逻辑泛化到**异构系统接入**：Connector 接口、Connector Registry、Session Manager。

区别：JDBC 只覆盖数据库；MUCP 覆盖数据库、SSH、Web、邮件、FTP、SMB、RDP、MQ 等。

> JDBC 让程序不再关心“怎么连数据库”；MUCP 要让 Agent 不再关心“怎么连系统”。

## 参与贡献

本规范处于 Draft 1.0，欢迎就以下方向提 Issue / PR：

- 消息编码与传输绑定（HTTPS / gRPC / 本地 IPC）
- 凭证引用的统一 URI 方案
- 连接器 manifest 的字段完备性
- 能力移交 MCP 的适配层接口
- 与现有 Agent 框架（LangChain / AutoGPT / MCP hosts）的集成

许可证：MIT。

