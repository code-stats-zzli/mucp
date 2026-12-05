/* MUCP 演示页 · 在线试跑 */
(function () {
  'use strict';
  var U = window.MucpUI;

  var runUrl = document.getElementById('runUrl');
  var runBody = document.getElementById('runBody');
  var runBtn = document.getElementById('runBtn');
  var runChain = document.getElementById('runChain');
  var runMeta = document.getElementById('runMeta');
  var runResp = document.getElementById('runResp');

  function setMeta(html) { runMeta.innerHTML = html; }

  runBtn.addEventListener('click', function () {
    var url = runUrl.value.trim();
    if (!url) { return; }
    runBtn.disabled = true;
    U.result(runResp, '请求中…', true);
    var p = /mucp\/invoke|closeAll/.test(url) || /mucp\/connect/.test(url)
      ? U.post(url, runBody.value.trim())
      : U.getText(url);
    p.then(function (res) {
      U.paint(runResp, U.show(url, res));
      setMeta('<span class="' + (res.status < 400 ? 'tag-ok' : 'tag-err') + '">HTTP ' + res.status
        + '</span><span>耗时 <b>' + res.ms + 'ms</b></span>');
    }).catch(function (e) {
      U.result(runResp, '// 请求失败：' + e.message
        + '\n// 若以 file:// 直接打开本页，同源请求会被浏览器拦截；请从 http://localhost:28080/ 访问。');
    }).then(function () { runBtn.disabled = false; });
  });

  runChain.addEventListener('click', function () {
    runChain.disabled = true;
    var out = [];
    U.result(runResp, '执行链路中…', true);
    var key = 'github';
    var sid = null;

    U.post('/mucp/connect?key=' + key)
      .then(function (r) {
        out.push(U.show('1) connect ' + key, r));
        var d = U.json(r); sid = d ? d.sessionId : null;
        return U.post('/mucp/invoke/' + key + '?capability=fetchPage&url='
          + encodeURIComponent('https://github.com/login'));
      })
      .then(function (r) {
        out.push(U.show('2) invoke fetchPage', r));
        return sid ? U.getText('/mucp/session/' + sid)
          : Promise.resolve({ status: 0, ms: 0, text: '(无 sessionId)' });
      })
      .then(function (r) {
        out.push(U.show('3) session', r));
        return U.post('/mucp/session/' + key);
      })
      .then(function (r) {
        out.push(U.show('4) close ' + key, r));
        U.paint(runResp, out.join('\n\n'));
        setMeta('<span class="tag-ok">链路完成</span><span>4 次调用</span>');
      })
      .catch(function (e) {
        U.paint(runResp, out.join('\n\n') + '\n\n// 链路中断：' + e.message);
        setMeta('<span class="tag-err">链路中断</span>');
      })
      .then(function () { runChain.disabled = false; });
  });
})();
