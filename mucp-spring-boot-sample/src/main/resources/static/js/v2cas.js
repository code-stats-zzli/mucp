/* MUCP 2.0 演示页 · v2 CAS 单点登录（纯 HTTP）面板 */
(function () {
  'use strict';

  var metaEl = document.getElementById('v2casMeta');
  var respEl = document.getElementById('v2casResp');
  var runBtn = document.getElementById('v2casRunBtn');
  if (!metaEl || !respEl || !runBtn) { return; }

  function chip(text) {
    var s = document.createElement('span');
    s.className = 'chip';
    s.textContent = text;
    return s;
  }

  function loadMeta() {
    fetch('/mucp/v2/cas/scenario')
      .then(function (r) { return r.json(); })
      .then(function (d) {
        metaEl.innerHTML = '';
        metaEl.appendChild(chip('版本 ' + d.version));
        metaEl.appendChild(chip('协议 ' + d.protocol));
        metaEl.appendChild(chip('纯 HTTP · 无需浏览器'));
        (d.extensionPoints || []).forEach(function (p) { metaEl.appendChild(chip(p)); });
        var cred = document.getElementById('v2casCred');
        if (cred) { cred.textContent = d.username + ' / ' + d.password; }
        var u = document.getElementById('v2casUser');
        var p = document.getElementById('v2casPass');
        if (u && !u.value) { u.value = d.username; }
        if (p && !p.value) { p.value = d.password; }
      })
      .catch(function () {
        metaEl.textContent = '元数据加载失败';
      });
  }

  function run() {
    var user = document.getElementById('v2casUser').value.trim();
    var pass = document.getElementById('v2casPass').value;
    runBtn.disabled = true;
    respEl.textContent = '正在执行 v2 CAS 六步握手…';
    var body = 'username=' + encodeURIComponent(user) + '&password=' + encodeURIComponent(pass);
    fetch('/mucp/v2/cas/run', {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: body
    })
      .then(function (r) { return r.json(); })
      .then(function (d) {
        respEl.textContent = JSON.stringify(d, null, 2);
      })
      .catch(function (e) {
        respEl.textContent = '执行失败：' + e.message;
      })
      .then(function () { runBtn.disabled = false; });
  }

  runBtn.addEventListener('click', run);
  loadMeta();
})();
