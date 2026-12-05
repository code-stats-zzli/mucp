/* MUCP 演示页 · 公共工具：高亮、请求、复制、Tab、密码切换、运行时状态 */
(function () {
  'use strict';

  var U = window.MucpUI = {};

  U.esc = function (s) {
    return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  };

  U.hl = function (json) {
    var safe = U.esc(json);
    return safe.replace(/("(?:\\u[\da-fA-F]{4}|\\[^u]|[^\\"])*"(\s*:)?|\b(?:true|false|null)\b|-?\d+(?:\.\d*)?(?:[eE][+\-]?\d+)?)/g,
      function (m) {
        var cls = 'j-num';
        if (m.charAt(0) === '"') {
          cls = /:$/.test(m) ? 'j-key' : 'j-str';
        } else if (m === 'true' || m === 'false') {
          cls = 'j-bool';
        } else if (m === 'null') {
          cls = 'j-null';
        }
        return '<span class="' + cls + '">' + m + '</span>';
      });
  };

  U.pretty = function (text) {
    try { return JSON.stringify(JSON.parse(text), null, 2); }
    catch (e) { return text; }
  };

  U.paint = function (el, str) { el.innerHTML = U.hl(str); };

  U.post = function (url, body) {
    var t0 = performance.now();
    var init = { method: 'POST', credentials: 'same-origin' };
    if (body) {
      init.headers = { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' };
      init.body = body;
    }
    return fetch(url, init).then(function (r) {
      return r.text().then(function (text) {
        return { status: r.status, ms: Math.round(performance.now() - t0), text: text };
      });
    });
  };

  U.getText = function (url) {
    var t0 = performance.now();
    return fetch(url, { credentials: 'same-origin' }).then(function (r) {
      return r.text().then(function (text) {
        return { status: r.status, ms: Math.round(performance.now() - t0), text: text };
      });
    });
  };

  U.show = function (label, res) {
    return '// ' + label + '  →  HTTP ' + res.status + ' · ' + res.ms + 'ms'
      + '\n' + U.pretty(res.text);
  };

  U.json = function (res) {
    try { return JSON.parse(res.text); } catch (e) { return null; }
  };

  /* 固定尺寸结果区：写入内容不推动周围元素，只在容器内滚动。 */
  U.result = function (el, text, busy) {
    el.textContent = text || '请求中…';
    el.classList.toggle('is-busy', !!busy);
  };

  U.form = function (pairs) {
    return pairs.map(function (p) {
      return encodeURIComponent(p[0]) + '=' + encodeURIComponent(p[1] == null ? '' : p[1]);
    }).join('&');
  };

  U.zone = function (el, on) {
    el.classList.toggle('zone-off', !on);
    Array.prototype.forEach.call(el.querySelectorAll('input,select,button'), function (node) {
      node.disabled = !on;
    });
  };

  /* 复制按钮 */
  document.addEventListener('click', function (ev) {
    var btn = ev.target.closest ? ev.target.closest('.copy') : null;
    if (!btn) { return; }
    var src = document.querySelector(btn.getAttribute('data-copy'));
    if (!src) { return; }
    var text = src.textContent;
    var done = function () {
      var old = btn.textContent;
      btn.textContent = '已复制';
      setTimeout(function () { btn.textContent = old; }, 1400);
    };
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(done, function () { fallback(text, done); });
    } else {
      fallback(text, done);
    }
  });

  function fallback(text, done) {
    var ta = document.createElement('textarea');
    ta.value = text; ta.style.position = 'fixed'; ta.style.opacity = '0';
    document.body.appendChild(ta); ta.select();
    try { document.execCommand('copy'); done(); } catch (e) { /* ignore */ }
    document.body.removeChild(ta);
  }

  /* 接入方式的 Tab 切换（只处理显式声明 data-tabs 的容器，不影响页面级 Tab 与分类 Tab） */
  Array.prototype.forEach.call(document.querySelectorAll('.tabs[data-tabs]'), function (bar) {
    bar.addEventListener('click', function (ev) {
      var tab = ev.target.closest('.tab');
      if (!tab || !bar.contains(tab)) { return; }
      Array.prototype.forEach.call(bar.querySelectorAll('.tab'), function (t) { t.classList.remove('active'); });
      tab.classList.add('active');
      Array.prototype.forEach.call(document.querySelectorAll('[id^="p-"]'), function (p) {
        if (p.closest('#start')) { p.hidden = true; }
      });
      var target = document.getElementById(tab.getAttribute('data-pane'));
      if (target) { target.hidden = false; }
    });
  });

  /* 密码显示切换 */
  U.bindPwToggle = function (btnId, inputId) {
    var btn = document.getElementById(btnId);
    var input = document.getElementById(inputId);
    if (!btn || !input) { return; }
    btn.addEventListener('click', function () {
      var show = input.type === 'password';
      input.type = show ? 'text' : 'password';
      btn.textContent = show ? '隐藏' : '显示';
    });
  };
  U.bindPwToggle('demoPassToggle', 'demoPass');
  U.bindPwToggle('fpPassToggle', 'fpPass');

  /* 运行时状态 */
  var mockPill = document.getElementById('mockPill');
  U.getText('/mucp/endpoints')
    .then(function (res) {
      var d = U.json(res);
      if (!d) { throw new Error('bad response'); }
      mockPill.textContent = d.mock ? 'mock = true · 无需账号即可跑通' : 'mock = false · 走真实端点';
      mockPill.className = 'pill ' + (d.mock ? 'on' : 'off');
    })
    .catch(function () {
      mockPill.textContent = '静态打开 · 接口不可达';
      mockPill.className = 'pill off';
    });
})();
