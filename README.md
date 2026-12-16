# MUCP — Model Unified Connection Protocol

> 面向 AI Agent / 模型运行时的**统一接入控制协议**。
>
> MUCP 管"连得上、认证过、会话在、能力可移交"；MCP 管"能干什么、怎么调"；策略层管"允不允许、审不审计"。

- 状态：**v2.0.0**（v1 内核保持兼容；v2 内核与 CAS 自动化登录已实现）
- 提议者：zhouzuoli
- 实证项目：[CodeStats](https://gitee.com/zhouzuoli/code-stats.git)（WWAIC 全周项目 AI 工程实证）
- **完整架构与流程图（v2.0.0 现状）**：[docs/v2/architecture-flow.md](docs/v2/architecture-flow.md)
- 配置与驱动模型：[docs/v1/design-v1.md](docs/v1/design-v1.md)（v1 的权威说明）
- **运行时全链路（配置 → 解析 → 驱动 → 连接 → 授权 → 能力）**：[docs/v1/walkthrough-v1.md](docs/v1/walkthrough-v1.md)
- **v2 设计稿（四层模型 / 兼容契约 / SSO / CAS / 验证码流程）**：[docs/v2/design-v2.md](docs/v2/design-v2.md)

---

## 1. 定位

MUCP 运行在应用层协议**之上**：不替代 HTTP / SSH / MySQL wire / SMTP，而是把它们纳入统一的接入控制面。

```text
Agent / Model
   │  mucp.connect.request（只带端点 key / 凭证引用）
   ▼
MCP Layer        能力语义
   │
   ▼
MUCP Runtime     Probe → Resolve → Verify → Auth → Session → Handoff
   │
   ├── Connectors  能力层：web / database / ssh / mail（可扩展）
   └── Drivers     连接层：类加载 → 原生句柄 → 授权（骨架固定执行，可按模式跳过）
   │
   ▼
Target Systems   原生协议
```

MCP 没有定义"如何识别一个未知端点、如何找到并加载驱动、如何吸收登录流程、如何托管已认证会话"。MUCP 补这一层，把每接一个系统都要重写的探测/登录/重试逻辑，变成一次配置。

## 2. v1 的两个核心概念

| 概念 | 回答的问题 | 身份 | 带版本？ |
|---|---|---|---|
| 连接器（connector） | 能连哪一类系统 | `id`，如 `database-connector` | 否 |
| 型号（system） | 具体是哪个系统 | 连接器下的 `key`，如 `mysql` | 否 |
| MUCP 驱动（`mucpDrivers[]`） | 谁开连接 | `id` + `class`，都唯一 | **否** |
| 版本段（`versions[]`） | 某版本用哪个底层驱动类 | `range → class` | 是 |

- **连接器是能力层**：四个内置（`web-connector` / `database-connector` / `ssh-connector` / `mail-connector`），负责探测与能力调用。
- **驱动是连接层**：负责 `Class.forName`、建立原生连接、注入凭证。驱动在**定义时**绑死所属连接器，端点不能把它挪到别的连接器上。
- **中间那层"大类驱动"不存在**：不写驱动就用连接器的内置默认驱动，不写型号就用连接器默认型号。

## 3. 开箱即用：内置目录

`mucp/src/main/resources/mucp-default.yml` 是内置目录，装了：

| 连接器 | 型号数 | 示例 |
|---|---|---|
| `web-connector` | 17 | `generic-http`（默认，HTTP 不是 HTTPS）、`generic-https`、`github`、`gitlab`、`gitee`、`jenkins`、`jira`、`nacos`、`grafana`、`kibana`、`sonarqube`、`prometheus`、`nextcloud` … |
| `database-connector` | 13 | `mysql`（默认）、`oracle`、`postgresql`、`sqlserver`、`mariadb`、`tidb`、`oceanbase`、`starrocks`、`dameng`、`kingbase`、`gaussdb`、`db2`、`clickhouse` |
| `ssh-connector` | 5 | `linux`（默认）、`windows`、`network-device`、`jump-host`、`linux-key` |
| `mail-connector` | 10 | `generic-imaps`（默认）、`generic-imap`、`mail-163`、`mail-126`、`mail-qq`、`mail-gmail`、`mail-outlook`、`mail-aliyun`、`mail-sina`、`mail-exchange` |

合计 45 个型号。同一份文件里还有：4 个 MUCP 驱动（`web-driver` / `database-driver` / `ssh-driver` / `mail-driver`）、5 种授权策略、16 条端口指纹 + 10 条服务指纹、8 个 `unsupported` 提示。版本段把型号映射到底层驱动类名，例如 `mysql` 的 `>=8.0 → com.mysql.cj.jdbc.Driver`、`* → com.mysql.jdbc.Driver`。

## 4. 上层怎么覆盖（application.yml）

和内置目录**同一份 schema**，只写差异：

```yaml
mucp:
  base-config: classpath:mucp-default.yml

  # 换实现：id / connector 必须与代码侧 @MucpDriverBinding 一致
  mucpDrivers:
    - id: web-driver
      connector: web-connector
      class: com.omni.framework.mucp.sample.driver.SampleWebDriver
      source: classpath
      default: true

  connectors:
    web-connector:
      systems:
        github:
          auth: basic                 # 只改授权，host/port/协议继承下层
        internal-portal:              # 新增型号
          protocol: http
          ports: [7001]
          auth: form-cookie
    database-connector:
      systems:
        mysql:                        # 覆盖版本段
          versions:
            - {range: ">=8.0", class: com.mysql.cj.jdbc.Driver}
            - {range: "*", class: com.mysql.jdbc.Driver}

  authStrategies:
    - id: corp-sso                    # 参数化内置：不写 Java 也能出新策略
      template: form-login
      options: {loginPath: /sso/login, usernameField: loginName, scheme: cookie}
    - id: oauth2-demo                 # 协议确有差异时才写类
      class: com.omni.framework.mucp.sample.auth.OAuth2DemoStrategy

  fingerprints:
    ports:
      - {name: https, port: 443, connector: web-connector, system: generic-https, protocol: https, confidence: 99}

  endpoints:
    github:                           # 只写 system + 凭证，其余由目录补齐
      system: github
      credential: vault://sample/github
      auth: oauth2-demo
    mysql_local:
      system: mysql
      version: 8.0.36                 # 版本 → JDBC 驱动类名
      host: 127.0.0.1
      credential: vault://sample/mysql
    pg_report:
      url: jdbc:postgresql://10.0.0.22:5432/report   # 只给 URL，host/port/方言自动拆

  credentials:
    github: {type: TOKEN, username: demo, secret: "${MUCP_GITHUB_TOKEN:}"}
```

覆盖优先级（逐字段，上层赢）：

```text
端点显式 > 指纹识别 > application.yml 的 mucp.* > classpath:mucp-default.yml > 连接器默认型号
```

> 为什么 `mucp.*` 不走 `@ConfigurationProperties`：底层驱动字段必须叫 `class`，而 JavaBean 的 `class` 只读，绑定器写不进去。starter 改为把 `mucp.*` 的原始属性树还原成 Map，交给与文件完全相同的解析器，因此两份文件写法一致、只需要一套规则。

## 5. 快速使用

### 5.1 纯 Java（内置目录 + 演示端点）

```bash
mvn clean package
java -jar mucp/target/mucp-1.0.0-exec.jar --brief
```

输出四类各一遍 `RESOLVED / PROBE / RESOLVE / VERIFY / AUTH / SESSION / HANDOFF / INVOKE`，失败为 0：

```text
[1/4] github  web-connector/github  github.com:443  protocol=https  driver=web-driver
  RESOLVED  driverClass=(驱动内置默认)  auth=token-header  sources={connector=user, system=user, protocol=catalog, host=catalog, port=catalog, mucpDriver=catalog, auth=catalog}
  PROBE     systemType=web  protocol=https  confidence=90  banner=HTTP/1.1 200 OK (mock)
  AUTH      scheme=token-header  tokenRef=tokenref://header/conn_...（凭证已脱敏）
  HANDOFF   mcp://mucp/local/sess_...  capabilities=[fetchPage, listApi, inspectParams, upload, download]
  INVOKE    fetchPage  success=true  data={"url":"https://github.com","status":200,...}
[2/4] mysql_demo  database-connector/mysql  127.0.0.1:3306  protocol=mysql  driver=database-driver
  RESOLVED  driverClass=com.mysql.cj.jdbc.Driver  auth=password  sources={... host=user ...}
  INVOKE    query  success=true  data={"rows":[{"id":1,"name":"alice"},{"id":2,"name":"bob"}],"rowCount":2,"mock":true}
[3/4] ssh_demo  ssh-connector/linux  127.0.0.1:22  protocol=ssh  driver=ssh-driver
[4/4] mail_demo  mail-connector/mail-163  imap.163.com:993  protocol=imaps  driver=mail-driver
...
 汇总: 成功 4 / 4，失败 0，活动会话已全部回收
```

`driverClass` 里写"驱动内置默认"表示这个型号没有版本段——底层类名由驱动自己决定（Web 用 `HttpURLConnection`、SSH 用 JSch、邮件用 `jakarta.mail.Session`）；只有需要按版本换类的型号（如各类数据库）才在目录里写 `versions`。

### 5.2 Java API

```java
MucpConfig config = YamlConfigLoader.loadFromClasspath("mucp-default.yml");
MucpSessionBuilder builder = new MucpSessionBuilder(config);

// 只传端点 key：host/port/驱动/授权都是启动时解析并校验过的结果
MucpConnection connection = builder.connect(config.fact("github"));

// Connection 只管连接与关闭；能力由持有该连接的 statement 执行
CapabilityStatement statement = connection.statement();
Map<String, String> params = new LinkedHashMap<String, String>();
params.put("url", "https://github.com/dashboard");
CapabilityInvocation invocation = statement.invoke("fetchPage", params);

statement.close();   // 只关语句，连接仍可用
connection.close();

// 会话门面：拿到会话就能办事；管理器只做注册与生命周期
MucpSession session = builder.build(config.fact("github"));
CapabilityInvocation viaSession = session.invoke("fetchPage", params);
builder.sessionManager().close(session.getSessionId());
builder.sessionManager().closeAll();
```

两条调用路径最终是同一条：`session.invoke(...)` 内部走 `connection.statement().invoke(...)`；
管理器上没有 `invoke(id, ...)` 与 `connection(id)`，避免同一动作分叉。

**默认 `mock=false`（LIVE）**：真实登录（Web）或真实建连（DB/SSH/Mail）。想无账号跑通演示，把
`mucp.runtime.mock` 设为 `true`（集成测试固定用 true，与开发配置无关）：

```java
config.runtime().setMock(false);   // LIVE：真实登录（Web）或真实建连（DB/SSH/Mail）
config.runtime().setMock(true);    // 全流程模拟：策略层返回固定 Cookie，连接器返回预览数据
```

mock 不是驱动的分支：授权骨架 `authenticate` 是 final，mock 只是把策略换成 `MockAuthStrategy`。

LIVE 模式下 Web 的登录由骨架执行 `AuthStrategy.login`：真实 POST 到登录地址，
从 `Set-Cookie` / 响应体取授权态；401 时自动续期并重试一次，403 直接按权限不足失败。

### 5.3 Spring Boot 示例

```bash
mvn clean install
cd mucp-spring-boot-sample
mvn spring-boot:run                                    # 默认 H2（内存），开箱可跑
MUCP_DB_URL=jdbc:mysql://127.0.0.1:3306/mucp \
MUCP_DB_USER=root MUCP_DB_PASSWORD=secret \
MUCP_DB_DRIVER=com.mysql.cj.jdbc.Driver \
MUCP_DB_PLATFORM=mysql mvn spring-boot:run             # 换真实 MySQL 业务库
```

业务库只用来演示 starter 与真实 `DataSource` 共存（`@DependsOnDatabaseInitialization` + `schema-h2.sql` 建审计表），和 MUCP 自己的端点配置无关。

启动后打开 `http://localhost:28080/`。页面顶部是**页面级 Tab**，一次只显示一个板块，顺序为：
指纹识别 → 场景测试 → 是什么 → 运行流程 → 如何接入 → 接口返回 → 在线试跑 → 能力对照；
地址栏 hash 可直接定位（如 `#fingerprint`）。结果区高度固定、内部滚动，左右两栏用 `minmax(0,1fr)` +
`min-width:0` 锁宽，长 JSON 在框内折行，**探测 / 测试的返回不会改变宽度或推动布局**。
每个板块的「探测结果」和「执行结果」是**两个独立结果框**：`fpProbeResp` / `fpExecResp`、
`demoProbeResp` / `demoExecResp`，识别依据不会被建连或调用的返回覆盖。

1. **指纹识别**：四类目标全部是公开可达地址——Web 有 GitHub / Gitee / httpbin Basic，
   数据库有 db4free.net / mysql.sqlpub.com / sql11.freemysqlhosting.net，SSH 与邮箱有
   `test.rebex.net:22` / `:993`；清单由接口下发，带凭证提示，也可手输任意 `host:port`。
   点「探测」后，探测器实际看到的横幅 / 响应头**原样**显示在醒目框 `fpRaw`，例如
   `banner=SSH-2.0-RebexSSH_8.0.9820`、`banner=V 11.8.9-MariaDB-log ...`、`http.status=200 server=github.com`；
   不做解析、翻译或重排。判定依据按 ① 地址 ② 端口规则 ③ 原始指纹 ④ 服务规则 ⑤ 探测器结论
   ⑥ 置信度阈值 ⑦ 目录字段 ⑧ 生效来源 ⑨ 已知系统校验 ⑩ 认证方式编号列出。
   `canConnect=true` 才开放凭证输入；带公开凭证的目标会自动预填（REBEX `demo/password`），
   可选 `params` 一并透传（Rebex 自签证书用 `mail.ssl.trust=*`），建连后可用任意参数调用能力。
2. **场景测试**：八个场景覆盖四大类——Web 五种授权策略（Basic / Token / Form-Cookie / API Key / OAuth2
   密码模式，全部指向应用内 `/demo-site/*` 真实端点）、H2 内存库 JDBC、REBEX 公共 SSH 22 与 IMAPS 993。
   公共地址预设 + 演示凭证，密码输入框右侧可「显示 / 隐藏」，可直接改密码并点「保存演示密码」
   （空值恢复默认）；「认证并调用」用本次提交的凭证走完整建连骨架。
   「探测」按钮只跑目录解析 + 指纹识别，返回系统、协议、认证方式与逐条依据，不建连；
   「认证并调用」的结果写进独立执行框，不会冲掉探测依据。
页面的 JS 拆成独立模块：`static/js/core.js`（工具）、`api.js`（接口浏览器）、`runner.js`（在线试跑）、
   `scenario.js`（场景测试）、`fingerprint.js`（指纹识别）、`page-tabs.js`（页面级 Tab），
   按顺序加载，共用 `window.MucpUI`。

对应接口：`GET /mucp/demo/scenarios`、`POST /mucp/demo/password`、`POST /mucp/demo/run`、
`GET /mucp/probe/targets`、`POST /mucp/probe`（返回 `canConnect` 供页面判断是否开放凭证输入）、
`POST /mucp/probe/connect`、`POST /mucp/probe/invoke`、`POST /mucp/probe/close`。
明文密码不进 URL、不进返回结果、不写审计。

示例配置（`application.yml`）是 v1 的完整样本：四大类连接器都配、数据库给了 Oracle / MySQL / PostgreSQL 三种版本段、其他各一个示例、覆盖项与驱动各一个示例、8 个端点覆盖"只写 system"到"只给 URL"四种粒度。

REST 接口：

| 接口 | 作用 |
|---|---|
| `GET /mucp/catalog` | 连接器 → 型号（协议 / 端口 / 授权 / 版本段）+ 冲突端口 |
| `GET /mucp/endpoints` | 每个端点的生效值 + 字段来源（user / probe / catalog） |
| `GET /mucp/drivers` | 驱动列表：id / connector / class / source / default |
| `GET /mucp/fingerprints?port=443` | 端口归属：索引命中或规则命中 |
| `POST /mucp/probe?address=db4free.net:3306` | 指纹探测：系统、认证、`fingerprint.raw` 原文、编号依据、`canConnect` |
| `POST /mucp/probe/connect?address=…&username=…&password=…&params=…` | 识别后建连，返回 sessionId 与能力清单；`params` 为目标自带可选参数 |
| `POST /mucp/probe/invoke?sessionId=…&capability=…` | 通用能力调用（任意业务参数） |
| `POST /mucp/demo/password?scenario=web-basic&password=…` | 改演示密码（空值恢复默认） |
| `POST /mucp/connect?key=github` | 六阶段控制面，返回 sessionId / mcpServer / sources |
| `POST /mucp/invoke/{key}?capability=fetchPage` | 数据面能力 |
| `GET /mucp/web/fetch` `GET /mucp/db/query` `GET /mucp/ssh/exec` `GET /mucp/mail/list` | 四类语义化接口（自动 connect） |
| `GET /mucp/session/{id}` · `DELETE /mucp/session/{key}` · `POST /mucp/closeAll` | 会话查询与回收 |
| `GET /mucp/audit` | 每次 connect 的审计行（证明 starter 与业务数据源初始化顺序正确） |

### 5.4 作为依赖

```xml
<dependency>
  <groupId>com.omni.framework</groupId>
  <artifactId>mucp-spring-boot-starter</artifactId>
  <version>1.0.0</version>
</dependency>
<!-- 内置驱动在注册时即实例化，原生依赖需使用方显式声明 -->
<dependency><groupId>com.github.mwiede</groupId><artifactId>jsch</artifactId><version>0.2.0</version></dependency>
<dependency><groupId>com.mysql</groupId><artifactId>mysql-connector-j</artifactId><version>8.4.0</version></dependency>
<dependency><groupId>com.sun.mail</groupId><artifactId>jakarta.mail</artifactId><version>2.0.1</version></dependency>
```

## 6. 能力对照

| 连接器 | 能力名 | 主要参数 | 真实模式行为 |
|---|---|---|---|
| `web-connector` | `fetchPage` | `url` | HTTP GET，沿用登录后的 Cookie |
| `database-connector` | `query` | `sql` | JDBC 查询，返回列与行 |
| `ssh-connector` | `exec` | `command` | JSch 执行命令，返回 stdout / stderr / exitCode |
| `mail-connector` | `listMessages` | `folder`、`limit` | IMAP 读取邮件 |

## 7. 扩展

| 目标 | 做法 |
|---|---|
| 加型号 | 只改 YAML：`connectors.<id>.systems.<key>` |
| 换底层驱动类 | 改型号的 `versions[].class` |
| 换 MUCP 驱动实现 | `mucpDrivers[].class`（id / connector 不变） |
| 加连接器域 | 实现 `ConnectorModule`（连接器 id + 驱动 + 默认授权）并写 `META-INF/services/com.omni.framework.mucp.module.ConnectorModule`；型号清单仍写 YAML |
| 换 MUCP 驱动类 | YAML `mucpDrivers[].class`；驱动身份（`@MucpDriverBinding` 的 id / connector）不可改 |
| 远端下发驱动 | `source: download` + `location` / `sha256` / `signature`，双校验通过才 `URLClassLoader` 加载 |
| 加一类连接器 | `extends AbstractConnector`；必答 `probe` / `describeCapabilities`，有可填充请求时实现 `request()`（默认 null 表示协议内认证），实现四参数 `execute(c, cap, params, AuthRequest)`；必填参数放 `validate()`；能力名写进 manifest 的 `capabilityHint`。授权填充、过期预续期、401 重试、403 直接失败与审计由骨架给全，不用写授权代码；登记 SPI，域由 `ConnectorModule` 声明 |
| 加授权方式 | 常规站点先试配置：`authStrategies[].template`（form-login / token-exchange / basic / api-key / password）+ `options`，不写 Java。确有协议差异时才 `implements AuthStrategy`（只需 `id` + `login` 一个方法），或继承 `FormLoginStrategy` 覆写 `preLogin` / `postLogin` 中的一个；SPI 文件或 Bean 或配置 `class` 三种注册方式都可 |
| 加授权携带方式 | 实现 `AuthCarrier`（一个 `carry(AuthRequest, AuthState)`），由 `AuthStrategy#carrier()` 返回；连接器不用改。签名、多个头、query 参数走这条 |
| 新增连接器域（驱动） | `extends AbstractDriver` 只实现 `openNative` + `closeNative`；授权流程默认继承（LOGIN），协议内已认证写 `authMode() = EMBEDDED`，不认证写 `NONE`。只有在授权态会随续期变化时才写 `adopt()`，把 `AuthContext.with(source, sink)` 接到句柄上 |
| 改授权续期 | `AuthStrategy#renew` 有默认实现（再登录一次）；需要 refresh_token / 签名轮换就覆写它。续期闭环在 `AuthContext`，连接器与驱动不用改 |
| 加探测器 | 实现 `Probe`（`id` / `order` / `supports` / `probe`），返回 `ProbeVerdict`（没看到就留 null），`config.registerProbe(...)` 注册；改判规则不写在探测器里 |
| 换建连编排 | 换一步：`extends DefaultConnectionBuilder` 覆写对应阶段；换整条：`extends AbstractConnectionBuilder` 实现六阶段（含 `settle()` 定稿点），声明 Bean 即替换默认编排 |
| 改端点输入 | 三种输入（URL 串 / YAML 端点 / url+props）只在 `EndpointSpec` 归一；解析结果是 `EndpointFacts`，唯一出口 `toUrl()` |
| 改探测结论用法 | 结论是 `ProbeVerdict`（对象传递）；URL 上只有 `probeId / probeConfidence / probeProtocol` 三个只读快照，任何判定都不读它们 |
| 加识别规则 | `fingerprints.ports` / `fingerprints.services` / `fingerprints.unsupported` |

`download` 的两道校验职责分离：`sha256` 校验包字节，`signature`（HMAC-SHA256）校验描述内容；任一失败抛 `MUCP_CONNECTOR_INTEGRITY_FAILED`，绝不加载未校验的外部代码。

## 8. 仓库结构

```text
./                                  # 父项目 mucp-parent（pom）
mucp/                               # 核心：Runtime 六层 + 四类连接器 + 内置目录 mucp-default.yml
mucp-spring-boot-starter/           # 自动装配：RuntimeConfig / ConnectorRegistry / DriverRegistry / MucpRuntime
mucp-spring-boot-sample/            # 可运行示例：四大类配置 + 覆盖示例 + REST + 审计
docs/
  v1/                               # v1 产品线：当前已实现的代码与历史设计稿
    design-v1.md                    # v1 配置与驱动模型（权威）
    walkthrough-v1.md               # 运行时全链路：配置怎么加载、连接怎么建立
    design-v3.md                    # v3 设计稿（已落地：三段参数模型 + 七阶段 + 两条骨架）
  v2/                               # v2 架构代际：内核 + CAS 已实现
    architecture-flow.md            # v2.0.0 完整架构与流程图（现状）
    design-v2.md                    # 四层模型 / 兼容契约 / SSO / CAS / 多种认证完整流程 / 迁移计划（设计稿）
  docs/                             # 与版本无关的通用文档（描述当前代码）
    SPEC-MUCP.md                    # 协议规范
    architecture.md                 # 完整架构设计（组件地图 / 对象模型 / 七阶段 + SETTLE / 两条骨架 / 扩展指南）
    connector-interface.md          # Connector v3.3 契约（七步模板与钩子）
    extension-points.md             # 现有扩展点 + 后续路线（Observability / DataRef / 版本化）
    security.md                     # 安全边界
  schemas/                          # 消息与清单 schema
  examples/                         # 四类连接器的 manifest 示例
```

## 9. 测试

```bash
mvn -o test
```

83 个测试全绿：

- `CatalogModelTest`（17）：目录完整性、驱动绑定与唯一性、端口冲突、逐字段覆盖、版本段选类、URL 反推、指纹消歧、unsupported 提示。
- `JdbcStyleFacadeTest`（8）：JDBC 式一行 `build(url)`、裸端点推断、凭证引用、会话复用与关闭。
- `MucpCoreTest`（35）：四类全流程、驱动注册与来源、download 完整性、明文凭证拒绝、能力调用、会话生命周期、
  事实 → URL 单一转换、业务参数与路径透传、运行时选项不进 URL、授权策略按 id 取用、
  编排层不预加载驱动类、覆写单个阶段不改流程顺序。
- `EndpointFactsMergeTest`（4）：置信度 90 改判连接器、置信度 50 只补版本、显式连接器不被覆盖、未知型号视为不表态。
- `ModuleAssemblyTest`（3）：四个连接器域被 ServiceLoader 发现、先并入连接器再绑定驱动、校验幂等。
- `SampleApplicationTests`（16）：上层覆盖、五种驱动来源、端点启动期解析、指纹覆盖、四类 connect + invoke、
  语义接口与审计、八个演示场景的认证与能力调用、演示密码改写、公共目标清单、探测成功 / 未知 / 连不通、
  通用探测建连与调用。LIVE 模式下八场景（五种 Web 授权 + H2 + REBEX SSH/IMAPS）均已实测通过。

## 10. 已知边界

- 只做"接入 + 能力调用"，**不代理数据面流量**，否则会退化成网关。
- 端口冲突（22 / 443 / 993 等）必须显式指定 `system` 或写指纹规则，不做概率猜测。
- 数据库 / SSH 型号没有默认 `host`：地址无法推断，必须显式给。
- 探测不是装饰：结论是 `ProbeVerdict` 对象（系统、协议、版本、置信度、证据），合并规则集中在
  `EndpointFacts.merge`：置信度 ≥70 且型号在目录中才改判归属；30–70 只补版本与首页；用户显式写的
  connector / system 不会被覆盖。内置 TCP 横幅探测 + 连接器自述探测；更深的探测通过 `Probe` SPI 扩展。
- `mock: true` 是运行时选项（`RuntimeOptions`），不写进 URL：同一条 URL 在 mock / live 下语义一致。
- 目标 Java 8；JDK 27 下 Spring Boot 2.7 会打印 Tomcat native access 警告，不影响运行。

许可证：MIT。
