(function (token) {
  if (window.__lcode) return;
  window.__lcode = true;

  var last = '';
  var x = null;

  function cursorFor(el) {
    var view = el.ownerDocument.defaultView;
    var c = view.getComputedStyle(el).cursor.split(',').pop().trim();
    if (c !== 'auto') return c;
    if (el.isContentEditable || el.tagName === 'TEXTAREA') return 'text';
    if (el.tagName === 'INPUT') {
      return /^(button|submit|checkbox|radio|range|color|file)$/.test(el.type) ? 'default' : 'text';
    }
    return el.closest('a[href]') ? 'pointer' : 'default';
  }

  function report(el, force) {
    if (!el || !el.ownerDocument || !el.ownerDocument.defaultView) return;
    var c = cursorFor(el);
    if (force || c !== last) {
      last = c;
      window.Lcode.cursor(c);
    }
  }

  // Elemen di bawah mouse bisa berubah setelah klik tanpa mouse bergerak.
  function recheck(doc) {
    if (x) setTimeout(function () { report(doc.elementFromPoint(x[0], x[1]), true); }, 60);
  }

  function attach(doc) {
    if (!doc || doc.__lcodeAttached) return;
    doc.__lcodeAttached = true;
    doc.addEventListener('mousemove', function (e) {
      x = [e.clientX, e.clientY];
      report(e.target, false);
    }, true);
    doc.addEventListener('mouseover', function (e) {
      if (e.target.tagName === 'IFRAME') enter(e.target);
      report(e.target, true);
    }, true);
    doc.addEventListener('mouseup', function () { recheck(doc); }, true);
  }

  function enter(frame) {
    try {
      attach(frame.contentDocument);
      if (!frame.__lcodeLoad) {
        frame.__lcodeLoad = true;
        frame.addEventListener('load', function () { enter(frame); });
      }
    } catch (ignored) {
      // Iframe beda asal tidak bisa dibaca.
    }
  }

  attach(document);

  // Dipanggil aplikasi dengan posisi mouse sebagai pecahan lebar dan tinggi layar.
  window.__lcodeAt = function (fx, fy) {
    var px = fx * window.innerWidth;
    var py = fy * window.innerHeight;
    var el = document.elementFromPoint(px, py);
    while (el && el.tagName === 'IFRAME') {
      var inner = null;
      var box = el.getBoundingClientRect();
      try {
        inner = el.contentDocument.elementFromPoint(px - box.left, py - box.top);
      } catch (ignored) {
        // Iframe beda asal.
      }
      if (!inner) break;
      px -= box.left;
      py -= box.top;
      el = inner;
    }
    return el ? cursorFor(el) : 'default';
  };

  // Letak area terminal dan tombol di judul panel, sebagai pecahan ukuran layar.
  window.__lcodeLayout = function () {
    var w = window.innerWidth;
    var h = window.innerHeight;
    function box(el) {
      if (!el || !el.offsetHeight || !el.offsetWidth) return null;
      var r = el.getBoundingClientRect();
      return [r.left / w, r.top / h, r.width / w, r.height / h];
    }
    var panel = document.querySelector('.part.panel');
    var xterm = panel && panel.querySelector('.xterm');
    if (!xterm || !xterm.offsetHeight) return { terminal: null, actions: null };
    return {
      terminal: box(panel.querySelector(':scope > .content')),
      actions: box(panel.querySelector('.title .title-actions'))
    };
  };

  // Clipboard: WebView tidak mengizinkan halaman membaca clipboard, jadi lewat Android.
  var clip = navigator.clipboard;
  if (clip) {
    Object.defineProperty(clip, 'readText', {
      configurable: true,
      value: function () { return Promise.resolve(window.Lcode.paste(token)); }
    });
    Object.defineProperty(clip, 'writeText', {
      configurable: true,
      value: function (text) {
        window.Lcode.copy(token, String(text));
        return Promise.resolve();
      }
    });
  }

  // Cadangan Ctrl+V: dipakai hanya kalau tidak ada yang menangani tempelan.
  var pasted = 0;
  document.addEventListener('paste', function () { pasted = Date.now(); }, true);
  window.addEventListener('keydown', function (e) {
    if (!(e.ctrlKey && !e.shiftKey && !e.altKey && e.key.toLowerCase() === 'v')) return;
    var started = Date.now();
    setTimeout(function () {
      var el = document.activeElement;
      var editable = el && (el.isContentEditable || /^(INPUT|TEXTAREA)$/.test(el.tagName));
      if (e.defaultPrevented || pasted >= started || !editable) return;
      var text = window.Lcode.paste(token);
      if (text) document.execCommand('insertText', false, text);
    }, 120);
  }, true);
})('__TOKEN__');
