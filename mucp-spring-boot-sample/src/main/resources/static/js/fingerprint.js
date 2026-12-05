/* MUCP 演示页 · 指纹识别：公共目标、探测依据、凭证认证、通用能力调用 */
(function () {
  'use strict';
  var U = window.MucpUI;

  var fpData = null;
  var fpCategory = null;
  var fpSession = null;
  var fpCanConnect = false;
  var fpCapParams = {};
  var fpSelectedTarget = null;
  var fpTabsEl = document.getElementById('fpTabs');
  var fpExamplesEl = document.getElementById('fpExamples');
  var fpAddressEl = document.getElementById('fpAddress');
  var fpProbeBtn = document.getElementById('fpProbeBtn');
  var fpResetBtn = document.getElementById('fpResetBtn');
  var fpSummaryEl = document.getElementById('fpSummary');
  var fpBasisEl = document.getElementById('fpBasis');
  var fpRawEl = document.getElementById('fpRaw');
  var fpRawCountEl = document.getElementById('fpRawCount');
  var fpProbeRespEl = document.getElementById('fpProbeResp');
  var fpExecRespEl = document.getElementById('fpExecResp');
  var fpCredEl = document.getElementById('fpCred');
  var fpInvokeEl = document.getElementById('fpInvoke');
  var fpUserEl = document.getElementById('fpUser');
  var fpPassEl = document.getElementById('fpPass');
  var fpConnectBtn = document.getElementById('fpConnectBtn');
  var fpCloseBtn = document.getElementById('fpCloseBtn');
  var fpCapabilityEl = document.getElementById('fpCapability');
  var fpParamsEl = document.getElementById('fpParams');
  var fpInvokeBtn = document.getElementById('fpInvokeBtn');
  var fpHintEl = document.getElementById('fpHint');

  function fpBadge(cls, text) {
    return '<span class="badge ' + cls + '">' + U.esc(text) + '</span>';
  }

  function fpPaint(label, obj, exec) {
    var text = '// ' + label + '\n' + JSON.stringify(obj, null, 2);
    U.paint(exec ? fpExecRespEl : fpProbeRespEl, text);
  }

  /* 区域固定尺寸，切换只改可用性，不改布局高度。 */
  function fpResetZones() {
    fpCanConnect = false;
    fpSession = null;
    fpCapParams = {};
    U.zone(fpCredEl, false);
    U.zone(fpInvokeEl, false);
  }

  function fpClear() {
    fpResetZones();
    U.result(fpProbeRespEl, '选择地址后点「探测」。');
    U.result(fpExecRespEl, '连接成功后点「调用能力」。');
    fpSummaryEl.innerHTML = '';
    fpBasisEl.textContent = '探测后逐条列出：端口规则、原始字符串、服务规则、目录字段、字段来源、置信度阈值与可达性。';
    fpRawEl.className = 'raw-banner empty';
    fpRawEl.textContent = '探测器实际看到的横幅 / 响应头会原样显示在这里，不做解析、翻译或重排。';
    fpRawCountEl.textContent = 'RAW · 等待探测';
    fpHintEl.textContent = '选择公共地址或输入任意 host:port 后点「探测」。';
  }

  function fpSelect(category) {
    fpCategory = category;
    fpSelectedTarget = null;
    fpClear();
    Array.prototype.forEach.call(fpTabsEl.children, function (tab) {
      tab.classList.toggle('active', tab.getAttribute('data-id') === category);
    });
    fpExamplesEl.innerHTML = '';
    (fpData ? fpData.targets : []).forEach(function (t) {
      if (t.category !== category) { return; }
      var chip = document.createElement('button');
      chip.type = 'button';
      chip.className = 'chip';
      chip.textContent = t.label + ' · ' + t.address
        + (t.username ? ' · ' + t.username + '/' + t.password : '');
      chip.title = t.credentialHint || '';
      chip.addEventListener('click', function () {
        fpSelectedTarget = t;
        fpAddressEl.value = t.address;
        if (t.username) { fpUserEl.value = t.username; fpPassEl.value = t.password; }
        fpHintEl.textContent = (t.credentialHint || '') + ' 点「探测」开始。';
      });
      fpExamplesEl.appendChild(chip);
    });
    var first = null;
    (fpData ? fpData.targets : []).forEach(function (t) {
      if (t.category === category && first === null) { first = t; }
    });
    fpAddressEl.value = first ? first.address : '';
    fpHintEl.textContent = '已选「' + category + '」。点「探测」查看系统、认证方式与判定依据。'
      + (fpData && fpData.mock ? ' 当前 mock=true，未实际联网。' : ' 当前为 LIVE，会真实检查 TCP 可达性。');
  }

  /* 场景页改过的演示密码，指纹页也跟着用；两个模块各自取数，不依赖加载顺序。 */
  function credentialForCategory() {
    /* 场景 id 是 web-basic 等五种授权，指纹分类只有 web，这里做一次显式映射。 */
    var scenarioId = { web: 'web-basic', database: 'database', ssh: 'ssh', mail: 'mail' }[fpCategory]
      || fpCategory;
    var found = null;
    (window.MucpScenarioData ? window.MucpScenarioData.scenarios : []).forEach(function (s) {
      if (s.id === scenarioId) { found = s; }
    });
    return found;
  }

  U.getText('/mucp/demo/scenarios')
    .then(function (res) {
      window.MucpScenarioData = U.json(res);
      return U.getText('/mucp/probe/targets');
    })
    .then(function (res) {
      var d = U.json(res);
      if (!d) { throw new Error('bad response'); }
      fpData = d;
      var categories = [];
      (d.targets || []).forEach(function (t) {
        if (categories.indexOf(t.category) < 0) { categories.push(t.category); }
      });
      categories.forEach(function (category) {
        var tab = document.createElement('div');
        tab.className = 'tab';
        tab.setAttribute('data-id', category);
        tab.textContent = category.toUpperCase();
        tab.addEventListener('click', function () { fpSelect(category); });
        fpTabsEl.appendChild(tab);
      });
      if (categories.length > 0) { fpSelect(categories[0]); }
    })
    .catch(function () {
      fpHintEl.textContent = '公共目标加载失败。请从 http://localhost:28080/ 访问，而不是直接打开文件。';
    });

  fpResetBtn.addEventListener('click', fpClear);

  fpProbeBtn.addEventListener('click', function () {
    fpProbeBtn.disabled = true;
    U.result(fpProbeRespEl, '探测中…', true);
    fpResetZones();
    fpSummaryEl.innerHTML = '';
    fpRawEl.className = 'raw-banner empty';
    fpRawEl.textContent = '探测中…';
    fpRawCountEl.textContent = 'RAW · 读取中';
    U.post('/mucp/probe', U.form([['address', fpAddressEl.value.trim()]]))
      .then(function (res) {
        var d = U.json(res);
        fpPaint('探测 ' + fpAddressEl.value.trim(), d || res.text, false);
        if (!d) { return; }

        /* 探测器原话单独高亮框原样展示：不解析、不翻译、不重排。 */
        var raw = (d.fingerprint && d.fingerprint.raw) || d.rawFingerprint;
        if (raw) {
          fpRawEl.className = 'raw-banner';
          fpRawEl.textContent = raw;
          var signals = (d.fingerprint && d.fingerprint.rawBanners) || [];
          fpRawCountEl.textContent = 'RAW · ' + signals.length + ' 段原文';
        } else {
          fpRawEl.className = 'raw-banner empty';
          fpRawEl.textContent = '（探测器没有拿到横幅 / 响应头原文）'
            + (d.error ? '\n原因：' + d.error : '');
          fpRawCountEl.textContent = 'RAW · 无原文';
        }

        fpSummaryEl.innerHTML =
          fpBadge(d.reachable ? 'ok' : 'err', d.reachable ? '可达' : '连不通')
          + fpBadge(d.known ? 'ok' : 'warn', d.system || '未知系统')
          + fpBadge('', '认证 ' + (d.auth || '无'))
          + fpBadge('', '置信度 ' + (d.confidence || 0));
        var lines = d.basis || [];
        fpBasisEl.innerHTML = lines.length
          ? lines.map(function (line) { return '<div>- ' + U.esc(line) + '</div>'; }).join('')
          : '<div>' + U.esc(d.error || '无依据') + '</div>';

        /* 只有 TCP 可达 + 识别为已知系统才开放凭证输入与认证。 */
        fpCanConnect = d.canConnect !== undefined
          ? d.canConnect === true
          : (d.reachable === true && d.success === true && d.known === true);
        if (fpCanConnect) {
          /* 公共目标自带公开凭证时优先；否则用场景页的演示凭证。 */
          var preset = (fpSelectedTarget && fpSelectedTarget.username)
            ? { username: fpSelectedTarget.username, password: fpSelectedTarget.password }
            : credentialForCategory();
          if (preset) {
            fpUserEl.value = preset.username || '';
            fpPassEl.value = preset.password || '';
          }
          U.zone(fpCredEl, true);
          fpHintEl.textContent = '连接可达，识别为「' + (d.system || '')
            + '」，认证方式「' + (d.auth || '') + '」。填写用户名密码后点「建立连接」，再做能力测试。';
        } else {
          U.zone(fpCredEl, false);
          fpHintEl.textContent = d.error || '本次地址不可达或未识别为已知系统，暂不能建立连接。';
        }
      })
      .catch(function (e) {
        U.result(fpProbeRespEl, '探测请求失败：' + e.message);
        fpSummaryEl.innerHTML = fpBadge('err', '请求失败');
      })
      .then(function () { fpProbeBtn.disabled = false; });
  });

  fpConnectBtn.addEventListener('click', function () {
    if (!fpCanConnect) { return; }
    fpConnectBtn.disabled = true;
    U.result(fpExecRespEl, '建立连接中…', true);
    U.post('/mucp/probe/connect', U.form([
      ['address', fpAddressEl.value.trim()],
      ['username', fpUserEl.value],
      ['password', fpPassEl.value],
      ['params', fpSelectedTarget ? (fpSelectedTarget.params || '') : '']
    ]))
      .then(function (res) {
        var d = U.json(res);
        fpPaint('建立连接', d || res.text, true);
        if (!d || !d.success) {
          fpHintEl.textContent = d ? ('连接失败：' + d.error) : '连接请求失败';
          return;
        }
        fpSession = d.sessionId;
        fpSummaryEl.innerHTML += fpBadge('ok', '会话已建立')
          + fpBadge('', '认证 ' + (d.auth || ''));
        fpCapParams = d.capabilityParams || {};
        fpCapabilityEl.innerHTML = '';
        (d.capabilities || []).forEach(function (cap) {
          var opt = document.createElement('option');
          opt.value = cap;
          opt.textContent = cap;
          fpCapabilityEl.appendChild(opt);
        });
        function fillParam() {
          var sample = fpCapParams[fpCapabilityEl.value] || ['param', ''];
          fpParamsEl.value = sample[0] + '=' + sample[1];
        }
        fillParam();
        fpCapabilityEl.onchange = fillParam;
        U.zone(fpInvokeEl, true);
        fpHintEl.textContent = '连接成功。选择能力、填参数后点「调用能力」；参数可任意扩展。';
      })
      .catch(function (e) {
        fpHintEl.textContent = '连接请求失败：' + e.message;
      })
      .then(function () { fpConnectBtn.disabled = false; });
  });

  fpCloseBtn.addEventListener('click', function () {
    if (!fpSession) { return; }
    U.post('/mucp/probe/close', U.form([['sessionId', fpSession]]))
      .then(function (res) {
        fpPaint('关闭会话', U.json(res) || res.text, true);
        fpSession = null;
        U.zone(fpInvokeEl, false);
        fpSummaryEl.innerHTML += fpBadge('warn', '会话已关闭');
      });
  });

  fpInvokeBtn.addEventListener('click', function () {
    if (!fpSession) { return; }
    fpInvokeBtn.disabled = true;
    var params = [];
    fpParamsEl.value.split(/[\n&]+/).forEach(function (pair) {
      var p = pair.trim();
      if (!p) { return; }
      var eq = p.indexOf('=');
      params.push([eq < 0 ? p : p.substring(0, eq).trim(), eq < 0 ? '' : p.substring(eq + 1).trim()]);
    });
    var pairs = [['sessionId', fpSession], ['capability', fpCapabilityEl.value]].concat(params);
    U.post('/mucp/probe/invoke', U.form(pairs))
      .then(function (res) {
        var d = U.json(res);
        fpPaint('调用 ' + fpCapabilityEl.value, d || res.text, true);
        fpSummaryEl.innerHTML += fpBadge(d && d.success ? 'ok' : 'err',
          (d && d.success ? '调用成功' : '调用失败') + ' · ' + fpCapabilityEl.value);
      })
      .catch(function (e) { fpHintEl.textContent = '调用请求失败：' + e.message; })
      .then(function () { fpInvokeBtn.disabled = false; });
  });
})();
