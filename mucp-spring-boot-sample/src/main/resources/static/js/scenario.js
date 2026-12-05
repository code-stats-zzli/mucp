/* MUCP 演示页 · 四类场景测试：显示/改密码、场景探测、认证并调用 */
(function () {
  'use strict';
  var U = window.MucpUI;

  var demoData = null;
  var demoCurrent = null;
  var demoTabsEl = document.getElementById('demoTabs');
  var demoExamplesEl = document.getElementById('demoExamples');
  var demoAddressEl = document.getElementById('demoAddress');
  var demoUserEl = document.getElementById('demoUser');
  var demoPassEl = document.getElementById('demoPass');
  var demoParamEl = document.getElementById('demoParam');
  var demoParamLabelEl = document.getElementById('demoParamLabel');
  var demoHintEl = document.getElementById('demoHint');
  var demoRunBtn = document.getElementById('demoRunBtn');
  var demoCloseBtn = document.getElementById('demoCloseBtn');
  var demoMetaEl = document.getElementById('demoMeta');
  var demoProbeRespEl = document.getElementById('demoProbeResp');
  var demoExecRespEl = document.getElementById('demoExecResp');
  var demoProbeBtn = document.getElementById('demoProbeBtn');
  var demoSavePassBtn = document.getElementById('demoSavePassBtn');
  var demoResetPassBtn = document.getElementById('demoResetPassBtn');
  var demoProbeSummary = document.getElementById('demoProbeSummary');

  function demoFind(id) {
    var found = null;
    (demoData ? demoData.scenarios : []).forEach(function (s) { if (s.id === id) { found = s; } });
    return found;
  }

  function demoSelect(id) {
    demoCurrent = demoFind(id);
    if (!demoCurrent) { return; }
    Array.prototype.forEach.call(demoTabsEl.children, function (tab) {
      tab.classList.toggle('active', tab.getAttribute('data-id') === id);
    });
    demoExamplesEl.innerHTML = '';
    demoCurrent.examples.forEach(function (ex) {
      var chip = document.createElement('button');
      chip.type = 'button';
      chip.className = 'chip';
      chip.textContent = ex.label + ' · ' + ex.address;
      chip.addEventListener('click', function () {
        demoAddressEl.value = ex.address;
        if (ex.username) { demoUserEl.value = ex.username; }
        if (ex.password) { demoPassEl.value = ex.password; }
      });
      demoExamplesEl.appendChild(chip);
    });
    demoAddressEl.value = demoCurrent.address;
    demoUserEl.value = demoCurrent.username;
    demoPassEl.value = demoCurrent.password;
    demoParamEl.value = demoCurrent.paramDefault;
    demoParamLabelEl.textContent = demoCurrent.paramLabel;
    demoHintEl.innerHTML = U.esc(demoCurrent.hint)
      + '<br>当前演示凭证：<b>' + U.esc(demoCurrent.username) + ' / ' + U.esc(demoCurrent.password)
      + '</b>。点输入框右侧「显示」可查看密码，直接改后点「保存演示密码」；建连实际使用本次提交的凭证。'
      + '<br>模式：' + (demoData.mock ? 'mock（不真实登录）' : 'LIVE（真实登录）');
    U.result(demoProbeRespEl, '点「探测」查看指纹识别结果。');
    U.result(demoExecRespEl, '点「认证并调用」查看授权摘要与返回数据。');
    demoMetaEl.innerHTML = '';
  }

  U.getText('/mucp/demo/scenarios')
    .then(function (res) {
      var d = U.json(res);
      if (!d) { throw new Error('bad response'); }
      demoData = d;
      window.MucpScenarioData = d;
      demoTabsEl.innerHTML = '';
      d.scenarios.forEach(function (s) {
        var tab = document.createElement('div');
        tab.className = 'tab';
        tab.setAttribute('data-id', s.id);
        tab.textContent = s.label;
        tab.addEventListener('click', function () { demoSelect(s.id); });
        demoTabsEl.appendChild(tab);
      });
      demoSelect(d.scenarios[0].id);
    })
    .catch(function () {
      demoHintEl.textContent = '场景元数据加载失败。请从 http://localhost:28080/ 访问，而不是直接打开文件。';
    });

  demoRunBtn.addEventListener('click', function () {
    if (!demoCurrent) { return; }
    demoRunBtn.disabled = true;
    U.result(demoExecRespEl, '认证中…', true);
    var body = U.form([
      ['scenario', demoCurrent.id],
      ['address', demoAddressEl.value.trim()],
      ['username', demoUserEl.value],
      ['password', demoPassEl.value],
      ['param', demoParamEl.value.trim()]
    ]);
    U.post('/mucp/demo/run', body).then(function (res) {
      var d = U.json(res);
      var ok = !!d && d.success === true;
      U.paint(demoExecRespEl, U.pretty(res.text));
      demoMetaEl.innerHTML = '<span class="' + (ok ? 'tag-ok' : 'tag-err') + '">'
        + (ok ? '认证成功' : '认证或调用失败') + '</span>'
        + '<span>HTTP ' + res.status + '</span><span>耗时 <b>' + res.ms + 'ms</b></span>';
    }).catch(function (e) {
      U.result(demoExecRespEl, '请求失败：' + e.message);
      demoMetaEl.innerHTML = '<span class="tag-err">请求失败</span>';
    }).then(function () { demoRunBtn.disabled = false; });
  });

  demoProbeBtn.addEventListener('click', function () {
    if (!demoCurrent) { return; }
    demoProbeBtn.disabled = true;
    U.result(demoProbeRespEl, '探测中…', true);
    demoProbeSummary.innerHTML = '';
    U.post('/mucp/probe', U.form([['address', demoAddressEl.value.trim()]]))
      .then(function (res) {
        U.paint(demoProbeRespEl, U.pretty(res.text));
        var d = U.json(res);
        if (!d) { return; }
        demoProbeSummary.innerHTML =
          '<span class="badge ' + (d.reachable ? 'ok' : 'err') + '">' + (d.reachable ? '可达' : '连不通') + '</span>'
          + '<span class="badge ' + (d.known ? 'ok' : 'warn') + '">' + U.esc(d.system || '未知系统') + '</span>'
          + '<span class="badge">认证 ' + U.esc(d.auth || '无') + '</span>'
          + '<span class="badge">置信度 ' + (d.confidence || 0) + '</span>'
          + (d.error ? '<span class="tag-err">' + U.esc(d.error) + '</span>' : '');
      }).catch(function (e) {
        U.result(demoProbeRespEl, '探测请求失败：' + e.message);
      }).then(function () { demoProbeBtn.disabled = false; });
  });

  function saveDemoPassword(password) {
    if (!demoCurrent) { return; }
    U.post('/mucp/demo/password', U.form([
      ['scenario', demoCurrent.id], ['password', password]
    ])).then(function (res) {
      var d = U.json(res);
      if (!d || !d.success) {
        demoProbeSummary.innerHTML = '<span class="tag-err">密码未保存</span>';
        return;
      }
      demoCurrent.password = d.password;
      window.MucpScenarioData = demoData;
      demoPassEl.value = d.password;
      demoSelect(demoCurrent.id);
      demoProbeSummary.innerHTML = '<span class="badge ok">演示密码已' + (d.reset ? '恢复默认' : '更新') + '</span>';
    });
  }
  demoSavePassBtn.addEventListener('click', function () { saveDemoPassword(demoPassEl.value); });
  demoResetPassBtn.addEventListener('click', function () { saveDemoPassword(''); });

  demoCloseBtn.addEventListener('click', function () {
    if (!demoCurrent) { return; }
    U.post('/mucp/demo/close', U.form([['scenario', demoCurrent.id]]))
      .then(function (res) {
        U.paint(demoExecRespEl, U.pretty(res.text));
        demoMetaEl.innerHTML = '<span class="tag-ok">会话已清理</span>';
      });
  });
})();
