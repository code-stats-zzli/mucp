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

仓库根是**父项目**（`com.omni.framework:mucp-parent:1.0.0`，`packaging=pom`），下面有三个**平级子模块**，都可打成 jar；协议规范文档独立放在 `docs/`。

```text
./                                       # 父项目：父 POM 统一版本 / 依赖 / 插件
  pom.xml                                # mucp-parent（packaging=pom，modules 三个子模块）

mucp/                                    # 子模块 1：com.omni.framework:mucp:1.0.0（核心 jar）
  src/main/java/                         # Runtime 六层 + 四类连接器实现
  src/main/resources/                    # manifest / SPI 注册 / 默认配置
  src/test/java/                         # 单元测试
  config/mucp-test.yml.example           # 真实账号配置模板（凭证不入库）
  target/mucp-1.0.0.jar                  # 可依赖 jar
  target/mucp-1.0.0-exec.jar             # 可执行 jar（main）

mucp-spring-boot-starter/                # 子模块 2：starter jar（可依赖）
mucp-spring-boot-sample/                 # 子模块 3：可运行 Spring Boot 胖 jar

docs/                                    # 协议规范文档目录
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

## 驱动化架构（配置可覆盖）

端口指纹、驱动注册、授权策略全部配置化，内置默认 < 用户配置（`mucp/config/mucp-test.yml`）< 环境变量：

```yaml
# 1) 端口指纹：不再写死代码，按 name 覆盖 / 支持多条与端口区间
fingerprints:
  - {name: ssh, port: 2222, systemType: ssh, protocol: ssh, confidence: 95, priority: 50}

# 2) 驱动注册表：一切皆是驱动，内置兜底 + 三种外部来源
drivers:
  - {id: my-web, source: classpath, className: "com.example.MyWebDriver",
     version: "2.1.0", priority: 100, authStrategy: oauth2}
  # source 还可选 download（sha256+signature 校验后加载）、database（读取驱动表）
  # 选择顺序：显式指定 > priority > version > 内置兜底；同类型可注册多个

# 3) 授权策略：token/cookie 获取方式可插拔
authStrategies:
  - {id: oauth2, className: "com.example.OAuth2Strategy"}
```

内置兜底：`form-cookie`、`token-header`、`basic`、`password`、`imap-password` 五种授权策略，以及 4 个 ServiceLoader 驱动。`download` 来源会先做 SHA-256 + HMAC 校验，失败抛 `MUCP_CONNECTOR_INTEGRITY_FAILED`，绝不加载未校验的外部代码。

## 快速使用

### 直接运行（mock 全流程，无需账号）

```bash
# 在仓库根执行
mvn clean install                              # 一次构建三个子模块
java -jar mucp/target/mucp-1.0.0-exec.jar --brief

# 若要用 mucp/config/mucp-test.yml 指定真实账号，在模块目录运行：
cd mucp && java -jar target/mucp-1.0.0-exec.jar config/mucp-test.yml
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

新增连接器有两种路线：① 类路线——实现 `MucpConnector`（含 `invoke` 方法）并在 `META-INF/services` 登记（内置兜底）；② 配置路线——配 `drivers[].className` 反射加载，或从 download/database 来源加载，无需改 Runtime 代码。授权策略实现 `AuthStrategy` 并在 `authStrategies[].className` 配置即可覆盖。

## Spring Boot 正式用法

三个平级子模块中，`mucp-spring-boot-starter` 负责自动装配，`mucp-spring-boot-sample` 是可运行示例。

```bash
# 在仓库根一次构建全部模块（核心 13 个测试 + 示例 6 个集成测试）
mvn clean install
cd mucp-spring-boot-sample
mvn spring-boot:run                              # 默认连接本机 MySQL，见下方“数据库配置”
mvn spring-boot:run -Dspring-boot.run.profiles=h2 # 无 MySQL 时用内存 H2 跑同一套示例
# 或 java -jar target/mucp-spring-boot-sample-1.0.0.jar --spring.profiles.active=h2
```

### 数据库配置

示例默认使用本机 MySQL 的 `mucp_sample` 库（URL 带 `createDatabaseIfNotExist=true`，库不存在会自动创建），
`schema-mysql.sql` / `data-mysql.sql` 在启动时由 Spring Boot 建表并写入 `db-web-driver` 驱动行。连接参数可用环境变量覆盖：

| 环境变量 | 默认值 |
|---|---|
| `MUCP_DB_URL` | `jdbc:mysql://localhost:3306/mucp_sample?createDatabaseIfNotExist=true&...` |
| `MUCP_DB_USER` | `root` |
| `MUCP_DB_PASSWORD` | 空 |
| `MUCP_DB_PLATFORM` | `mysql`（切到 `h2` 可离线运行） |

`mucp.drivers[db-registry]` 的 `location` / `username` / `password` 直接复用 `spring.datasource.*`，
`DriverManager` 与连接池访问同一个库；集成测试固定使用 `h2` profile，无需本机 MySQL。

引入依赖：

```xml
<dependency>
  <groupId>com.omni.framework</groupId>
  <artifactId>mucp-spring-boot-starter</artifactId>
  <version>1.0.0</version>
</dependency>
<!-- 内置驱动在注册时即实例化，四个 optional 原生依赖需显式声明 -->
<dependency><groupId>com.github.mwiede</groupId><artifactId>jsch</artifactId><version>0.2.0</version></dependency>
<dependency><groupId>com.mysql</groupId><artifactId>mysql-connector-j</artifactId><version>8.4.0</version></dependency>
<dependency><groupId>com.sun.mail</groupId><artifactId>jakarta.mail</artifactId><version>2.0.1</version></dependency>
```

### 配置与覆盖优先级

```text
classpath:mucp-default.yml  <  application.yml  <  profile / 环境变量  <  MucpDriverCustomizer  <  自定义 @Bean
```

- 标量用包装类型，未配置即保留下层值；`fingerprints` 按 name、其余按 id / endpoint key 覆盖。
- 环境变量示例：`MUCP_REGISTRY_SIGNING_SECRET`、`MUCP_GITHUB_TOKEN`、`MUCP_RUNTIME_MOCK=false`。
- 整体替换：自定义 `RuntimeConfig` / `DriverRegistry` / `DefaultAuthStrategyRegistry` / `MucpRuntime` Bean 即可（自动装配均带 `@ConditionalOnMissingBean`）。
- 编程式覆盖：实现 `MucpDriverCustomizer`，按 `@Order` 在注册表创建前修改配置。

### 四种驱动来源示例（都在示例工程里真实运行）

| 来源 | 配置位置 | 示例 |
|---|---|---|
| `builtin` | 内置默认 | ServiceLoader 发现的 ssh/database/web/mail，兜底 |
| `classpath` | `application.yml` → `mucp.drivers[].source: classpath` | `SampleWebDriver` 按 className 反射实例化 |
| `download` | `MucpDriverCustomizer` | 计算 jar 的 SHA-256 + 描述 HMAC 签名，验签后 `URLClassLoader` 加载；胖 jar 下从 `BOOT-INF/lib` 取包 |
| `database` | `application.yml` → `source: database` + `location(jdbcUrl)`/`query` | MySQL 表 `mucp_driver` 读出驱动行后反射加载；`jdbcDriver` / `username` / `password` 均可配置 |

`download` 的两道校验职责分离：`sha256` 校验下载包字节，`signature` 校验描述内容；任一失败抛 `MUCP_CONNECTOR_INTEGRITY_FAILED`，绝不加载外部代码。

授权策略两条扩展路线：`authStrategies[].className` 反射加载（示例 `OAuth2DemoStrategy`），或直接声明 `AuthStrategy` Bean（示例 `BeanTokenStrategy`，starter 自动注册）。驱动描述用 `authStrategy` 绑定策略 id。

IDE 中直接运行 `SampleApplication`（classpath 是各模块的 `target/classes` 目录）也已支持：`download` 示例会把目录型 code source 自动打成临时 jar 再验签加载，不再要求必须是 jar 文件。项目目标版本是 Java 8，建议用 JDK 8/17 运行；JDK 27 下 Spring Boot 2.7 会打印 Tomcat native access 警告，但不影响启动。

### 认证后怎么给具体业务方法用（HTTP / 数据库 / SSH / 邮件）

认证成功后拿到 `sessionId`，**业务代码只需要一个入口**：`runtime.invoke(sessionId, 能力名, 参数)`。四类能力对应关系：

| 类型 | 能力名 | 必填参数 | 返回数据 |
|---|---|---|---|
| HTTP/Web | `fetchPage` | `url`（可选，默认首页） | status / contentType / bodyPreview |
| 数据库 | `query` | `sql` | rows / rowCount |
| SSH | `exec` | `command` | stdout / stderr / exitCode |
| 邮件 | `listMessages` | `folder`、`limit`（可选） | messages / count |

**方式 A：Java 业务方法直接调用（推荐，无需 HTTP）**

sample 工程已提供业务服务层 `MucpCapabilityService`，把通用 `invoke` 封装成语义方法，业务代码注入即可用：

```java
@Service
public class ReportService {
    private final MucpCapabilityService mucp;

    public ReportService(MucpCapabilityService mucp) {
        this.mucp = mucp;
    }

    public String fetchDashboard() {
        MucpCapabilityService.PageResult page = mucp.fetchPage("github", "https://github.com/dashboard");
        return page.bodyPreview;                    // 已认证的 HTTP 抓取
    }

    public List<Map<String, Object>> loadUsers() {
        return mucp.query("mysql_local", "SELECT id, name FROM users").rows;  // 数据库查询
    }

    public String runHealthCheck() {
        return mucp.exec("ssh_local", "uptime").stdout;                       // SSH 执行命令
    }

    public int countInbox() {
        return mucp.listMessages("mail_163", "INBOX", 10).count;              // 邮件列表
    }
}
```

`MucpCapabilityService` 内部负责 connect（拿 sessionId）、会话过期自动重连、结果校验与强类型转换；调用方不接触凭证、token 与 `CapabilityInvocation` 细节。若不用 Spring，纯 Java 直接写：

```java
MucpRuntime runtime = MucpRuntime.create(YamlConfigLoader.loadFromClasspath("mucp-default.yml"));
MucpResult result = runtime.connect(new ConnectRequest("github.com", 443,
        "vault://test/github", "web-connector"));
String sid = result.getSession().getSessionId();

Map<String, String> params = new LinkedHashMap<String, String>();
params.put("url", "https://github.com/dashboard");
CapabilityInvocation inv = runtime.invoke(sid, "fetchPage", params);
if (inv.isSuccess()) {
    System.out.println(inv.getData());   // {url=..., status=200, bodyPreview=...}
}
runtime.close(sid);
```

**方式 B：通过 REST 让外部系统调用**

sample 已暴露四条语义接口（自动完成 connect）：

```bash
curl "http://localhost:28080/mucp/web/fetch?key=github&url=https%3A%2F%2Fgithub.com"
curl "http://localhost:28080/mucp/db/query?key=mysql_local&sql=SELECT+1+AS+ok"
curl "http://localhost:28080/mucp/ssh/exec?key=ssh_local&command=echo+mucp-ok"
curl "http://localhost:28080/mucp/mail/list?key=mail_163&folder=INBOX&limit=5"
```

实测响应（mock 模式，`"mock":true` 表明是模拟数据，真实登录需填账号并关掉 mock）：

```json
{"success":true,"data":{"url":"https://github.com","status":200,"bodyPreview":"...","bytes":2048,"mock":true}}
{"success":true,"data":{"sql":"SELECT 1 AS ok","rows":[{"id":1,"name":"alice"}],"rowCount":2,"mock":true}}
{"success":true,"data":{"command":"echo mucp-ok","stdout":"mock output for: echo mucp-ok","exitCode":0,"mock":true}}
{"success":true,"data":{"folder":"INBOX","messages":[...],"count":3,"mock":true}}
```

关键代码：`mucp-spring-boot-sample/src/main/java/.../service/MucpCapabilityService.java`（业务服务层）、`MucpController.java`（语义化 REST 接口）。

### 通用 REST 接口与真实响应

| 接口 | 作用 |
|---|---|
| `GET /mucp/drivers` | 查看所有驱动描述（id / source / version / priority / authStrategy） |
| `GET /mucp/fingerprints?port=443` | 查看最终生效的指纹规则，验证上层覆盖 |
| `POST /mucp/connect?key=github` | 走完六阶段控制面，返回 sessionId / mcpServer |
| `POST /mucp/invoke/{key}?capability=fetchPage` | 用会话执行数据面能力 |
| `GET /mucp/session/{sessionId}` / `DELETE /mucp/session/{key}` / `POST /mucp/closeAll` | 会话查询与回收 |

胖 jar 冒烟实测（端口 18080）：

```json
GET /mucp/drivers
{"drivers":[{"id":"ssh-connector","source":"builtin",...},
            {"id":"web-connector","source":"download","version":"2.0.0","priority":200,"authStrategy":"oauth2-demo"},
            {"id":"sample-web-driver","source":"classpath","version":"2.1.0","authStrategy":"bean-token"},
            {"id":"db-web-driver","source":"database","version":"3.0.0"}, ...]}

GET /mucp/fingerprints?port=443
{"name":"https","systemType":"web","protocol":"https","confidence":99,"priority":60}

POST /mucp/connect?key=github
{"connector":"sample-web-driver","authScheme":"bean-token","traceSize":5,"sessionId":"sess_...","mcpServer":"mcp://mucp/local/sess_..."}

POST /mucp/invoke/github?capability=fetchPage
{"capability":"fetchPage","success":true,"data":{"status":200,"bodyPreview":"...","mock":true}}
```

关键代码：`mucp-spring-boot-starter/src/main/java/.../spring/`（属性绑定与自动装配）、`mucp-spring-boot-sample/src/main/java/.../sample/config/SampleDriverConfiguration.java`（download 与策略覆盖）、`mucp-spring-boot-sample/src/main/resources/application.yml`（四种来源配置）、`mucp-spring-boot-sample/src/test/java/.../SampleApplicationTests.java`（6 个端到端测试）。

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

