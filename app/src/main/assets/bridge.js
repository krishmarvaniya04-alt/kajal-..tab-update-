(function () {
  if (window.__kajalBridge || !window.KajalBridge) { return; }
  window.__kajalBridge = true;
  var B = window.KajalBridge;

  // Clipboard: let "Copy link" buttons work inside the app
  try {
    var writeText = function (t) { try { B.copy(String(t)); } catch (e) {} return Promise.resolve(); };
    var write = function (items) {
      try {
        var it = items && items[0];
        if (it && it.types && it.types.indexOf('text/plain') >= 0) {
          return it.getType('text/plain').then(function (b) { return b.text(); }).then(function (t) { B.copy(t); });
        }
      } catch (e) {}
      return Promise.resolve();
    };
    var c = navigator.clipboard;
    if (c) {
      try { c.writeText = writeText; } catch (e) {}
      try { c.write = write; } catch (e) {}
    } else {
      Object.defineProperty(navigator, 'clipboard', {
        value: { writeText: writeText, write: write, readText: function () { return Promise.resolve(''); } },
        configurable: true
      });
    }
  } catch (e) {}

  // Share sheet
  try {
    Object.defineProperty(navigator, 'share', {
      value: function (d) {
        d = d || {};
        B.share(String(d.title || ''), String(d.text || ''), String(d.url || ''));
        return Promise.resolve();
      },
      configurable: true, writable: true
    });
    Object.defineProperty(navigator, 'canShare', {
      value: function () { return true; }, configurable: true, writable: true
    });
  } catch (e) {}

  // Downloads from blob: / data: links
  var EXT = {
    'application/pdf': '.pdf', 'image/png': '.png', 'image/jpeg': '.jpg', 'image/webp': '.webp',
    'image/gif': '.gif', 'text/plain': '.txt', 'text/csv': '.csv', 'text/html': '.html',
    'application/json': '.json', 'application/zip': '.zip',
    'application/vnd.openxmlformats-officedocument.wordprocessingml.document': '.docx',
    'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': '.xlsx',
    'application/vnd.openxmlformats-officedocument.presentationml.presentation': '.pptx'
  };
  function saveUrl(url, name) {
    fetch(url).then(function (r) { return r.blob(); }).then(function (blob) {
      var mime = blob.type || 'application/octet-stream';
      var nm = name || ('download-' + Date.now() + (EXT[mime] || ''));
      var id = B.beginSave(nm, mime);
      var fr = new FileReader();
      fr.onloadend = function () {
        var s = String(fr.result || '');
        var i = s.indexOf(',');
        var data = i >= 0 ? s.substring(i + 1) : '';
        var size = 262144;
        for (var p = 0; p < data.length; p += size) { B.chunk(id, data.substring(p, p + size)); }
        B.finish(id);
      };
      fr.readAsDataURL(blob);
    }).catch(function (e) { try { B.fail(String(e)); } catch (x) {} });
  }
  window.__kajalSaveBlob = saveUrl;

  var origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    var h = this.href || '';
    if (h.indexOf('blob:') === 0 || (h.indexOf('data:') === 0 && this.hasAttribute('download'))) {
      saveUrl(h, this.getAttribute('download'));
      return;
    }
    return origClick.apply(this, arguments);
  };
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest ? e.target.closest('a') : null;
    if (!a) { return; }
    var h = a.href || '';
    if (h.indexOf('blob:') === 0 && (a.hasAttribute('download') || a.target === '_blank')) {
      e.preventDefault();
      e.stopPropagation();
      saveUrl(h, a.getAttribute('download'));
    }
  }, true);
  // Report scrolling and typing so the app can auto-hide its toolbars
  try {
    var lastTop = new WeakMap();
    var pending = 0, sched = false;
    var flush = function () {
      sched = false;
      if (pending !== 0) { try { B.scrollBy(pending); } catch (e) {} pending = 0; }
    };
    document.addEventListener('scroll', function (e) {
      var t = e.target;
      var el = (t === document || t === document.documentElement || t === document.body)
        ? (document.scrollingElement || document.documentElement) : t;
      if (!el || typeof el.scrollTop !== 'number') { return; }
      var top = el.scrollTop;
      var prev = lastTop.get(el);
      lastTop.set(el, top);
      if (prev === undefined) { return; }
      pending += (top - prev);
      if (!sched) { sched = true; setTimeout(flush, 80); }
    }, true);
    document.addEventListener('focusin', function (e) {
      var t = e.target;
      if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)) {
        try { B.typing(true); } catch (x) {}
      }
    }, true);
    document.addEventListener('focusout', function () { try { B.typing(false); } catch (x) {} }, true);
  } catch (e) {}
  // Compact message box: slim one-row composer until the user taps or types in it (best effort)
  try {
    var enabled = false, hiddenEls = [], styledEl = null, mo = null, mtmr = null, ftmr = null;
    var PROPS = ['grid-template-areas', 'grid-template-columns', 'grid-template-rows', 'align-items'];
    var inputEl = function () {
      return document.getElementById('prompt-textarea') ||
             document.querySelector('form[data-type="unified-composer"] textarea') ||
             document.querySelector('form textarea') ||
             document.querySelector('form [contenteditable="true"]');
    };
    var findGrid = function (ta) {
      var el = ta.parentElement, steps = 0;
      while (el && el !== document.body && steps < 8) {
        if (el.children.length >= 2 && getComputedStyle(el).display === 'grid') { return el; }
        el = el.parentElement; steps++;
      }
      return null;
    };
    var isEmpty = function (ta) {
      var v = (typeof ta.value === 'string') ? ta.value : (ta.textContent || '');
      return v.trim() === '';
    };
    var restore = function () {
      if (styledEl) {
        for (var i = 0; i < PROPS.length; i++) { styledEl.style.removeProperty(PROPS[i]); }
        styledEl = null;
      }
      for (var k = 0; k < hiddenEls.length; k++) { try { hiddenEls[k].style.removeProperty('display'); } catch (e) {} }
      hiddenEls = [];
    };
    var hide = function (el) {
      if (hiddenEls.indexOf(el) < 0) { hiddenEls.push(el); }
      el.style.setProperty('display', 'none', 'important');
    };
    var applyCompact = function (ta) {
      var g = findGrid(ta);
      if (g) {
        if (styledEl && styledEl !== g) { restore(); }
        styledEl = g;
        g.style.setProperty('grid-template-areas', '"leading primary trailing"', 'important');
        g.style.setProperty('grid-template-columns', 'auto minmax(0,1fr) auto', 'important');
        g.style.setProperty('grid-template-rows', 'auto', 'important');
        g.style.setProperty('align-items', 'end', 'important');
        for (var i = 0; i < g.children.length; i++) {
          var c = g.children[i];
          var cls = (typeof c.className === 'string') ? c.className : '';
          var area = getComputedStyle(c).gridRowStart || '';
          if ((/grid-area:(header|footer)/.test(cls) || /header|footer/.test(area)) &&
              !c.querySelector('img,canvas,video') && c.textContent.trim() === '') {
            hide(c);
          }
        }
      }
      // hide the small "can make mistakes" notice under the box
      var form = g ? g.closest('form') : null;
      var scope = form && form.parentElement ? (form.parentElement.parentElement || form.parentElement) : null;
      if (scope) {
        var nodes = scope.querySelectorAll('div,span,p');
        for (var n = 0; n < nodes.length; n++) {
          var nd = nodes[n];
          if (nd.childElementCount === 0 && /can make mistakes/i.test(nd.textContent || '')) {
            var par = nd.parentElement;
            hide(par && par !== scope && par.textContent.trim() === nd.textContent.trim() ? par : nd);
          }
        }
      }
    };
    // compact only while the box is empty and not focused; tapping or typing expands it
    var refresh = function () {
      var ta = enabled ? inputEl() : null;
      if (ta) {
        var act = document.activeElement;
        var focused = !!act && (act === ta || ta.contains(act));
        if (!focused && isEmpty(ta)) { applyCompact(ta); return; }
      }
      restore();
    };
    var soon = function (ms) {
      if (ftmr) { clearTimeout(ftmr); }
      ftmr = setTimeout(function () { ftmr = null; refresh(); }, ms);
    };
    window.__kajalCompact = function (on) {
      enabled = !!on;
      if (enabled) {
        refresh();
        if (!mo && window.MutationObserver) {
          mo = new MutationObserver(function () {
            if (mtmr) { return; }
            mtmr = setTimeout(function () { mtmr = null; refresh(); }, 600);
          });
          mo.observe(document.documentElement, { childList: true, subtree: true });
        }
      } else {
        if (mo) { mo.disconnect(); mo = null; }
        restore();
      }
    };
    document.addEventListener('focusin', function () { if (enabled) { soon(20); } }, true);
    document.addEventListener('focusout', function () { if (enabled) { soon(150); } }, true);
    document.addEventListener('input', function () { if (enabled) { soon(40); } }, true);
    if (window.__kajalCompactOn) { window.__kajalCompact(true); }
  } catch (e) {}
})();
