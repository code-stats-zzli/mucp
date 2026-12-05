/* MUCP 演示页 · 接口浏览器：右侧选接口、展示实测返回 */
(function () {
  'use strict';
  var U = window.MucpUI;

  var API = [
    {
      id: 'demo-run', method: 'POST', path: '/mucp/demo/run?scenario=web', code: '200',
      desc: '测试页面用的场景入口：提交场景、地址、用户名与密码，服务端校验演示账号后走完整授权骨架并返回能力数据。密码不回显、不写审计。',
      params: [
        ['scenario', 'query', '必填', 'web / database / ssh / mail'],
        ['address', 'query', '选填', '公共地址，为空时用场景默认值'],
        ['username', 'query', '必填', '页面预填的演示账号'],
        ['password', 'query', '必填', '页面预填的演示密码'],
        ['param', 'query', '选填', 'url / sql / command / folder']
      ],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/demo/run" -d "scenario=web&address=https%3A%2F%2Fhttpbin.org%2Fbasic-auth%2Fuser%2Fpasswd&username=user&password=passwd"',
      resp: '{"scenario":"web","label":"Web 网页","capability":"fetchPage","mode":"DEMO-MOCK","success":true,"data":{"url":"https://httpbin.org/get","status":200,"bodyPreview":"mock page","mock":true},"auth":"cookie","tokenRef":"tokenref://mock/web","sessionId":"sess_demo","credentialRef":"vault://demo/tmp","elapsedMs":12}'
    },
    {
      id: 'demo-scenarios', method: 'GET', path: '/mucp/demo/scenarios', code: '200',
      desc: '四类场景元数据：公共地址预设、演示账号、能力参数名与当前 mock/LIVE 模式。页面初始化时读取，避免前端写死示例。',
      params: [],
      curl: 'curl -s http://localhost:28080/mucp/demo/scenarios',
      resp: '{"mock":true,"mode":"DEMO-MOCK","scenarios":[{"id":"web","label":"Web 网页","address":"https://httpbin.org/basic-auth/user/passwd","username":"user","password":"passwd","capability":"fetchPage"},{"id":"database","label":"Database 数据库","address":"127.0.0.1:3306","username":"demo","password":"mucp123","capability":"query"}]}'
    },
    {
      id: 'demo-password', method: 'POST', path: '/mucp/demo/password?scenario=web', code: '200',
      desc: '改演示页预填密码。空 password 表示恢复内置默认值；建连始终使用本次提交的凭证，不再被硬编码密码拦截。',
      params: [['scenario', 'query', '必填', 'web / database / ssh / mail'], ['password', 'query', '选填', '新的演示密码，空值恢复默认']],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/demo/password" -d "scenario=web&password=my-own-secret"',
      resp: '{"success":true,"scenario":"web","password":"my-own-secret","reset":false}'
    },
    {
      id: 'probe-targets', method: 'GET', path: '/mucp/probe/targets', code: '200',
      desc: '指纹识别 Tab 的公共目标清单：四大类全部是公开可达地址，带凭证提示与可选连接参数 params，页面上不写死；同时返回已注册的探测器 id。',
      params: [],
      curl: 'curl -s http://localhost:28080/mucp/probe/targets',
      resp: '{"mock":false,"probeIds":["tcp-fingerprint","connector:ssh-connector","connector:database-connector","connector:web-connector","connector:mail-connector"],"targets":[{"category":"web","label":"Web · GitHub","address":"https://github.com","port":443,"credentialHint":"公开页面，探测无需凭证","username":null,"password":null,"scenarioId":"web-basic","params":null},{"category":"database","label":"Database · db4free（MariaDB）","address":"db4free.net:3306","port":3306,"credentialHint":"公共 MySQL/MariaDB 测试机；探测无需凭证，登录需自行注册"},{"category":"ssh","label":"SSH · REBEX 公共测试机","address":"test.rebex.net:22","port":22,"username":"demo","password":"password"},{"category":"mail","label":"Mail · REBEX IMAPS（公开账号）","address":"test.rebex.net:993","port":993,"username":"demo","password":"password","params":"mail.ssl.trust=*"}]}'
    },
    {
      id: 'probe', method: 'POST', path: '/mucp/probe?address=db4free.net:3306', code: '200',
      desc: '按地址做目录解析 + 指纹探测：返回系统完整信息、认证方式、探测器原文（fingerprint.raw / rawBanners，页面原样高亮显示）与逐条编号依据。LIVE 模式先做 TCP 可达性检查，连不通会明确说明。canConnect=true 时才允许填凭证建连。',
      params: [['address', 'query', '必填', 'URL 或 host:port']],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/probe" -d "address=db4free.net:3306"',
      resp: '{"address":"db4free.net:3306","host":"db4free.net","port":3306,"reachable":true,"success":true,"canConnect":true,"known":true,"system":"mysql","connector":"database-connector","auth":"password","confidence":95,"rawFingerprint":"banner=V 11.8.9-MariaDB-log ... mysql_native_password | MySQL wire handshake | probes[tcp-fingerprint:95,connector:database-connector:90]","fingerprint":{"raw":"banner=V 11.8.9-MariaDB-log ...","rawBanners":["banner=V 11.8.9-MariaDB-log ...","MySQL wire handshake"]},"basis":["① 地址拆出 host=db4free.net、port=3306","② 端口 3306 命中指纹规则 mysql：...","③ 原始指纹 #1（原样）：banner=V 11.8.9-MariaDB-log ...","⑥ 置信度阈值：95 → ≥70，允许改判 connector / system","⑨ 目录校验：database-connector/mysql 是已知系统，允许继续认证"]}'
    },
    {
      id: 'probe-connect', method: 'POST', path: '/mucp/probe/connect', code: '200',
      desc: '指纹识别成功后用提交的凭证建连；服务端重新探测一次，凭证只活到建连结束。params 可传公共目标自带的可选连接参数（如 Rebex 自签证书 mail.ssl.trust=*）。返回 sessionId、认证方案与能力清单。',
      params: [['address', 'query', '必填', '与探测时相同'], ['username', 'query', '必填', '用户名'], ['password', 'query', '必填', '密码 / 授权码'], ['params', 'query', '可选', 'key=value&key=value，目标清单自带']],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/probe/connect" -d "address=test.rebex.net:993&username=demo&password=password&params=mail.ssl.trust=*"',
      resp: '{"success":true,"sessionId":"sess_probe_...","connector":"database-connector","system":"mysql","auth":"password","tokenRef":"tokenref://password/conn_...","credentialRef":"vault://probe/...","capabilities":["query","listTables","describeTable","explain"],"capabilityParams":{"query":["sql","SELECT 1 AS ok"]}}'
    },
    {
      id: 'probe-invoke', method: 'POST', path: '/mucp/probe/invoke', code: '200',
      desc: '通用能力调用：sessionId + capability + 任意业务参数，不按场景写死参数名。',
      params: [['sessionId', 'query', '必填', '建连返回的 sessionId'], ['capability', 'query', '必填', '能力清单里的任意一项'], ['其他', 'query', '按能力', '如 sql / url / command / folder']],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/probe/invoke" -d "sessionId=sess_probe_...&capability=query&sql=SELECT%201%20AS%20ok"',
      resp: '{"sessionId":"sess_probe_...","capability":"query","success":true,"data":{"sql":"SELECT 1 AS ok","rows":[{"1":1}],"rowCount":1,"mock":true},"error":null,"elapsedMs":2}'
    },
    {
      id: 'endpoints', method: 'GET', path: '/mucp/endpoints', code: '200',
      desc: '列出当前配置的 endpoint、是否 mock、配置来源路径。相当于“我有哪些可连的东西”。',
      params: [],
      curl: 'curl -s http://localhost:28080/mucp/endpoints',
      resp: '{"mock":true,"configPath":"spring-boot:classpath:mucp-default.yml","endpoints":{"github":{"endpoint":"github.com","port":443,"connector":"sample-web-driver","credentialRef":"vault://sample/github","systemType":"web","homeUrl":"https://github.com/login"},"gitee":{"endpoint":"gitee.com","port":443,"connector":"web-connector","credentialRef":"vault://sample/gitee","systemType":"web","homeUrl":"https://gitee.com/login"},"mail_163":{"endpoint":"imap.163.com","port":993,"connector":"mail-connector","credentialRef":"vault://test/mail_163","systemType":"mail","homeUrl":null},"mysql_local":{"endpoint":"127.0.0.1","port":3306,"connector":"database-connector","credentialRef":"vault://test/mysql_local","systemType":"mysql","homeUrl":null},"ssh_local":{"endpoint":"127.0.0.1","port":22,"connector":"ssh-connector","credentialRef":"vault://test/ssh_local","systemType":"ssh","homeUrl":null},"demo-db-web":{"endpoint":"demo.internal","port":8088,"connector":"db-web-driver","credentialRef":"vault://sample/demo","systemType":"web","homeUrl":"http://demo.internal:8088"},"spring-bean-demo":{"endpoint":"bean.internal","port":443,"connector":"spring-bean-web-driver","credentialRef":"vault://sample/bean","systemType":"web","homeUrl":"https://bean.internal/login"}}}'
    },
    {
      id: 'drivers', method: 'GET', path: '/mucp/drivers', code: '200',
      desc: '驱动注册表全量视图：来源、版本、优先级、是否内置、支持的 systemTypes 与绑定的授权策略。',
      params: [],
      curl: 'curl -s http://localhost:28080/mucp/drivers',
      resp: '{"drivers":[{"id":"ssh-connector","source":"builtin","version":"1.0.0","priority":10,"builtin":true,"systemTypes":["ssh","linux","unix"],"authStrategy":null},{"id":"database-connector","source":"builtin","version":"1.0.0","priority":10,"builtin":true,"systemTypes":["mysql","mariadb","database"],"authStrategy":null},{"id":"web-connector","source":"download","version":"2.0.0","priority":200,"builtin":false,"systemTypes":["web"],"authStrategy":"oauth2-demo"},{"id":"mail-connector","source":"builtin","version":"1.0.0","priority":10,"builtin":true,"systemTypes":["mail","163","qq-mail","exchange"],"authStrategy":null},{"id":"sample-web-driver","source":"classpath","version":"2.1.0","priority":100,"builtin":false,"systemTypes":["web"],"authStrategy":"bean-token"},{"id":"db-web-driver","source":"database","version":"3.0.0","priority":80,"builtin":false,"systemTypes":["web"],"authStrategy":"oauth2-demo"},{"id":"spring-bean-web-driver","source":"spring-bean","version":"bean","priority":500,"builtin":false,"systemTypes":["web","http-service"],"authStrategy":null}]}'
    },
    {
      id: 'fingerprints', method: 'GET', path: '/mucp/fingerprints?port=443', code: '200',
      desc: '端口指纹匹配。配置里的规则按 name 覆盖内置；返回 confidence 越高越可信，port 无匹配时回落 unknown。',
      params: [['port', 'query', '必填', '待判定的端口号']],
      curl: 'curl -s "http://localhost:28080/mucp/fingerprints?port=443"',
      resp: '{"port":443,"name":"https","systemType":"web","protocol":"https","confidence":99,"priority":60}'
    },
    {
      id: 'fingerprints2', method: 'GET', path: '/mucp/fingerprints?port=8088', code: '200',
      desc: '同一接口命中自定义规则 demo-web 的返回，说明“上层配置覆盖内置指纹”确实生效。',
      params: [['port', 'query', '必填', '待判定的端口号']],
      curl: 'curl -s "http://localhost:28080/mucp/fingerprints?port=8088"',
      resp: '{"port":8088,"name":"demo-web","systemType":"web","protocol":"http","confidence":95,"priority":50}'
    },
    {
      id: 'connect', method: 'POST', path: '/mucp/connect?key=github', code: '200',
      desc: '跑完 PROBE → RESOLVE → VERIFY → AUTH → SESSION → HANDOFF，返回会话 id、认证方案、mcpServer 与能力清单。会话在服务端内存里按 key 记住，后续 invoke 直接用。',
      params: [['key', 'query', '必填', 'mucp.endpoints 下的 key']],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/connect?key=github"',
      resp: '{"requestId":"req_fd80ef5068ac464fac1851e401ad1240","systemType":"web","protocol":"https","connector":"sample-web-driver","connectorVersion":"2.1.0","manifestId":"sample-web-driver","authScheme":"bean-token","tokenRef":"tokenref://bean-token/conn_067ef6bb63124361821790fcc7651c3f","sessionId":"sess_3198c3b3494b4b04beace8da39e46456-caf6098e317e5621","mcpServer":"mcp://mucp/local/sess_3198c3b3494b4b04beace8da39e46456-caf6098e317e5621","capabilities":["fetchPage"],"traceSize":5,"elapsedMs":29}'
    },
    {
      id: 'connect-db', method: 'POST', path: '/mucp/connect?key=mysql_local', code: '200',
      desc: '换个系统类型看差异：MySQL 走 mysql-wire 协议、password 授权，能力清单变成 query / listTables / describeTable / explain。',
      params: [['key', 'query', '必填', 'mucp.endpoints 下的 key']],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/connect?key=mysql_local"',
      resp: '{"requestId":"req_dd727066060d4a5ca0a5144eb4f4df8f","systemType":"mysql","protocol":"mysql-wire","connector":"database-connector","connectorVersion":"1.0.0","manifestId":"database-connector","authScheme":"password","tokenRef":"tokenref://database/conn_095acfc08b6e4c5d8f13023fbca7c391","sessionId":"sess_441728c64b6c459bb43035f18085f1a0-6a271785f574f8f5","mcpServer":"mcp://mucp/local/sess_441728c64b6c459bb43035f18085f1a0-6a271785f574f8f5","capabilities":["query","listTables","describeTable","explain"],"traceSize":5,"elapsedMs":4}'
    },
    {
      id: 'invoke', method: 'POST', path: '/mucp/invoke/{key}?capability=fetchPage', code: '200',
      desc: '用已认证会话执行一次数据面能力。data 是连接器真实返回（这里是 mock 的页面抓取结果），error 成功时为 null。',
      params: [
        ['key', 'path', '必填', '与 connect 时相同的 endpoint key'],
        ['capability', 'query', '必填', '能力名，见下方能力对照'],
        ['url', 'query', '按能力', 'fetchPage 的目标地址']
      ],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/invoke/github?capability=fetchPage&url=https%3A%2F%2Fgithub.com%2Flogin"',
      resp: '{"sessionId":"sess_3198c3b3494b4b04beace8da39e46456-caf6098e317e5621","connectorId":"sample-web-driver","capability":"fetchPage","success":true,"data":{"url":"https://github.com/login","status":200,"contentType":"text/html; charset=UTF-8","bodyPreview":"<html><head><title>MUCP mock page</title></head><body>Authenticated session active</body></html>","bytes":2048,"mock":true},"error":null,"elapsedMs":0}'
    },
    {
      id: 'invoke-db', method: 'POST', path: '/mucp/invoke/{key}?capability=query', code: '200',
      desc: '同一套调用语义换成 SQL：参数换成 sql，data 里是 rows / rowCount。连接器各异，但外层信封完全一致——这正是协议的价值。',
      params: [
        ['key', 'path', '必填', '与 connect 时相同的 endpoint key'],
        ['capability', 'query', '必填', 'query'],
        ['sql', 'query', '按能力', '要执行的查询语句']
      ],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/invoke/mysql_local?capability=query&sql=SELECT%20*%20FROM%20mucp_driver%20LIMIT%202"',
      resp: '{"sessionId":"sess_441728c64b6c459bb43035f18085f1a0-6a271785f574f8f5","connectorId":"database-connector","capability":"query","success":true,"data":{"sql":"SELECT * FROM mucp_driver LIMIT 2","rows":[{"id":1,"name":"alice"},{"id":2,"name":"bob"}],"rowCount":2,"mock":true},"error":null,"elapsedMs":0}'
    },
    {
      id: 'session', method: 'GET', path: '/mucp/session/{sessionId}', code: '200',
      desc: '会话详情：创建/过期时间、绑定的 endpoint 与凭证引用、能力发现地址、引擎连接引用、状态。expired 由 expiresAt 实时算出。',
      params: [['sessionId', 'path', '必填', 'connect 返回的 sessionId']],
      curl: 'curl -s "http://localhost:28080/mucp/session/sess_3198c3b3494b4b04beace8da39e46456-caf6098e317e5621"',
      resp: '{"sessionId":"sess_3198c3b3494b4b04beace8da39e46456-caf6098e317e5621","systemType":"web","connector":"sample-web-driver","endpoint":"github.com:443","credentialRef":"vault://sample/github","createdAt":"2026-12-01T09:55:17.594119600Z","expiresAt":"2026-12-01T10:25:17.594119600Z","capabilitiesEndpoint":"mucp://session/sess_3198c3b3494b4b04beace8da39e46456-caf6098e317e5621/capabilities","connectionRef":"conn_067ef6bb63124361821790fcc7651c3f","authTokenRef":"tokenref://bean-token/conn_067ef6bb63124361821790fcc7651c3f","state":"ACTIVE","expired":false}'
    },
    {
      id: 'close', method: 'DELETE', path: '/mucp/session/{key}', code: '200',
      desc: '按 endpoint key 关闭会话（内部映射到 sessionId）。返回 closed 表示是否真有会话被关掉，幂等。',
      params: [['key', 'path', '必填', 'endpoint key']],
      curl: 'curl -s -X DELETE "http://localhost:28080/mucp/session/github"',
      resp: '{"closed":true}'
    },
    {
      id: 'closeAll', method: 'POST', path: '/mucp/closeAll', code: '200',
      desc: '关闭全部会话并清空 key → sessionId 映射。应用 @PreDestroy 时也会走同一逻辑，避免残留。',
      params: [],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/closeAll"',
      resp: '{"closed":true}'
    },
    {
      id: 'err', method: 'POST', path: '/mucp/invoke/{key}（未 connect）', code: '500',
      desc: '典型失败形态：没 connect 就 invoke，服务端抛 IllegalStateException，被 Spring 默认错误处理器兜成标准错误体——注意它不是 MUCP 信封，业务上应判 HTTP 状态码。',
      params: [['key', 'path', '必填', '尚未 connect 的 key']],
      curl: 'curl -s -X POST "http://localhost:28080/mucp/invoke/gitee?capability=fetchPage&url=x"',
      resp: '{"timestamp":"2026-12-01T09:55:27.884+00:00","status":500,"error":"Internal Server Error","path":"/mucp/invoke/gitee"}'
    }
  ];

  var listEl = document.getElementById('apiList');
  var mEl = document.getElementById('aMethod');
  var pEl = document.getElementById('aPath');
  var codeEl = document.getElementById('aCode');
  var descEl = document.getElementById('aDesc');
  var paramsEl = document.getElementById('aParams');
  var curlEl = document.getElementById('aCurl');
  var curlNameEl = document.getElementById('aCurlName');
  var respEl = document.getElementById('aResp');

  API.forEach(function (item) {
    var row = document.createElement('div');
    row.className = 'api-item';
    row.setAttribute('data-id', item.id);
    var cls = item.method === 'GET' ? 'get' : (item.method === 'POST' ? 'post' : 'del');
    row.innerHTML = '<span class="m ' + cls + '">' + U.esc(item.method) + '</span>' +
                    '<span class="api-path">' + U.esc(item.path) + '</span>';
    row.addEventListener('click', function () { select(item.id); });
    listEl.appendChild(row);
  });

  function select(id) {
    var item = null;
    API.forEach(function (i) { if (i.id === id) { item = i; } });
    if (!item) { return; }
    Array.prototype.forEach.call(listEl.children, function (c) {
      c.classList.toggle('active', c.getAttribute('data-id') === id);
    });
    mEl.textContent = item.method;
    mEl.className = 'm ' + (item.method === 'GET' ? 'get' : (item.method === 'POST' ? 'post' : 'del'));
    pEl.textContent = item.path;
    codeEl.textContent = item.code;
    codeEl.className = 'pill' + (item.code === '200' ? ' on' : ' off');
    descEl.textContent = item.desc;

    if (item.params.length === 0) {
      paramsEl.innerHTML = '<tbody><tr><td colspan="3" style="color:var(--text-mute)">无请求参数</td></tr></tbody>';
    } else {
      var rows = '<thead><tr><th>参数</th><th>位置</th><th>必填</th><th>说明</th></tr></thead><tbody>';
      item.params.forEach(function (p) {
        rows += '<tr><td>' + U.esc(p[0]) + '</td><td>' + U.esc(p[1]) + '</td><td>' + U.esc(p[2]) +
                '</td><td style="color:var(--text-dim)">' + U.esc(p[3]) + '</td></tr>';
      });
      paramsEl.innerHTML = rows + '</tbody>';
    }

    curlEl.textContent = item.curl;
    curlNameEl.textContent = 'curl · ' + item.method + ' ' + item.path;
    respEl.innerHTML = U.hl(U.pretty(item.resp));
  }
  select('connect');
})();
