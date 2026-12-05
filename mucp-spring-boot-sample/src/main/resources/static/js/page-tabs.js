/* MUCP 演示页 · 页面级 Tab：一次只显示一个板块，切换不改变结果区尺寸 */
(function () {
  'use strict';

  var bar = document.getElementById('pageTabs');
  var panels = [];
  Array.prototype.forEach.call(document.querySelectorAll('section[data-page-panel]'), function (el) {
    panels.push(el);
  });

  function select(id) {
    Array.prototype.forEach.call(bar.children, function (btn) {
      btn.classList.toggle('active', btn.getAttribute('data-page') === id);
    });
    panels.forEach(function (panel) {
      panel.classList.toggle('active', panel.getAttribute('data-page-panel') === id);
    });
    if (location.hash !== '#' + id) {
      history.replaceState(null, '', '#' + id);
    }
    window.scrollTo({ top: 0, behavior: 'auto' });
  }

  bar.addEventListener('click', function (ev) {
    var btn = ev.target.closest ? ev.target.closest('.tab') : null;
    if (!btn || !bar.contains(btn)) { return; }
    select(btn.getAttribute('data-page'));
  });

  var initial = location.hash.replace('#', '');
  var known = false;
  panels.forEach(function (p) { if (p.getAttribute('data-page-panel') === initial) { known = true; } });
  if (known) { select(initial); }
})();
