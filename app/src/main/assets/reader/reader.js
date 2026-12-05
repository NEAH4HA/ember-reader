'use strict';
/*
 * Continuous-scroll EPUB renderer.
 * Chapters are fetched from the app (served straight from the zip) and appended or prepended
 * as you scroll; far-away chapters are dropped to keep memory low.
 * Position = (spine index, leaf block index, offset inside that block), so it survives
 * font/size/margin changes and lands on the same paragraph.
 */
(function () {
  var A = window.Android;
  var cfg = JSON.parse(A.init());
  var spine = cfg.spine, sizes = cfg.sizes, S = cfg.settings;
  var lower = spine.map(function (s) { return s.toLowerCase(); });
  var cum = [0];
  for (var i = 0; i < sizes.length; i++) cum.push(cum[i] + sizes[i]);
  var total = cum[spine.length] || 1;

  var root = document.getElementById('book');
  var userStyle = document.getElementById('user');
  var secs = {}, loading = {}, cssAdded = {};
  var ready = false, gen = 0, filling = false, pin = null, lastP = null, posTimer = 0, lastSent = '';
  var linkHistory = [];
  var MAX_SECS = 5;
  var BLOCK = 'p,h1,h2,h3,h4,h5,h6,li,blockquote,pre,figure,table,dt,dd,div,section,article,aside,header,footer,hr';

  if (cfg.lang) document.documentElement.lang = cfg.lang;

  function url(path) {
    return location.origin + '/' + path.split('/').map(encodeURIComponent).join('/');
  }
  function abs(h, base) {
    try { return new URL(h, base).href; } catch (e) { return h; }
  }

  // ------------------------------------------------------------------ styling

  var FONTS = {
    literata: '"Literata", "Noto Serif", serif',
    serif: '"Noto Serif", "Droid Serif", serif',
    sans: 'Roboto, "Noto Sans", sans-serif',
    mono: '"Droid Sans Mono", "Roboto Mono", monospace'
  };

  function css(s) {
    var ff = FONTS[s.font], r = [];
    r.push('html,body{background:' + s.bg + '!important;height:auto!important;overflow:visible!important;' +
      'columns:auto!important;column-count:auto!important;}');
    r.push('html{font-size:' + s.size + 'px!important;}');
    r.push('body{color:' + s.fg + '!important;font-size:' + s.size + 'px!important;margin:0!important;' +
      'padding:20px ' + s.margin + 'px 0!important;max-width:none!important;}');
    r.push('section.ch{line-height:' + s.lh + ';}');
    r.push('section.ch,section.ch *{color:' + s.fg + '!important;background-color:transparent!important;}');
    r.push('section.ch p,section.ch div,section.ch li,section.ch blockquote,section.ch dd,section.ch dt,' +
      'section.ch span{line-height:' + s.lh + '!important;}');
    if (ff) r.push('section.ch,section.ch *:not(code):not(pre):not(kbd):not(samp){font-family:' + ff + '!important;}');
    // Only text the book set as left/justified follows the setting; centred titles, scene breaks
    // and right-aligned text keep the publisher's alignment (see markAlign).
    if (s.align !== 'original') {
      r.push('section.ch [data-al]{text-align:' + s.align + '!important;text-align-last:auto!important;}');
    }
    // Never split words across lines.
    r.push('section.ch,section.ch *{-webkit-hyphens:manual!important;hyphens:manual!important;}');
    r.push('section.ch a,section.ch a *{color:' + s.link + '!important;text-decoration:none!important;}');
    // Night light on a light page: tint pictures the same way as the text and paper.
    if (s.night && s.light) r.push('section.ch img,section.ch svg{mix-blend-mode:multiply;}');
    return r.join('\n');
  }

  /** Adds a publisher stylesheet once; resolves when it has loaded (or failed, or after 3 s). */
  function addCss(href) {
    if (!S.publisher) return Promise.resolve();
    if (cssAdded[href]) return cssAdded[href];
    var l = document.createElement('link');
    l.rel = 'stylesheet';
    l.href = href;
    cssAdded[href] = new Promise(function (done) {
      l.onload = l.onerror = function () { done(); };
      setTimeout(done, 3000);
    });
    document.head.insertBefore(l, userStyle);
    return cssAdded[href];
  }
  function addStyle(text) {
    if (!S.publisher || !text) return;
    var k = 's' + text.length + ':' + text.slice(0, 200);
    if (cssAdded[k]) return;
    cssAdded[k] = 1;
    var st = document.createElement('style');
    st.textContent = text;
    document.head.insertBefore(st, userStyle);
  }

  // ------------------------------------------------------------------ chapters

  function build(i) {
    var u = url(spine[i]);
    return fetch(u).then(function (r) {
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.text();
    }).then(function (t) {
      var doc = new DOMParser().parseFromString(t, 'application/xhtml+xml');
      if (!doc.body || doc.getElementsByTagName('parsererror').length) {
        doc = new DOMParser().parseFromString(t, 'text/html');
      }
      var links = doc.getElementsByTagName('link'), sheets = [];
      for (var k = 0; k < links.length; k++) {
        var rel = (links[k].getAttribute('rel') || '').toLowerCase(), href = links[k].getAttribute('href');
        if (rel.indexOf('stylesheet') >= 0 && href) sheets.push(addCss(abs(href, u)));
      }
      var styles = doc.getElementsByTagName('style');
      for (k = 0; k < styles.length; k++) addStyle(styles[k].textContent);

      var sec = document.createElement('section');
      sec.className = 'ch';
      var bc = doc.body.getAttribute('class');
      if (bc) sec.className += ' ' + bc;
      sec.setAttribute('data-i', i);
      var kids = Array.prototype.slice.call(doc.body.childNodes);
      for (k = 0; k < kids.length; k++) sec.appendChild(document.importNode(kids[k], true));

      Array.prototype.forEach.call(sec.querySelectorAll('script,style,link,meta,title,iframe,object,embed'),
        function (e) { e.parentNode.removeChild(e); });
      Array.prototype.forEach.call(sec.querySelectorAll('[src]'), function (e) {
        e.setAttribute('src', abs(e.getAttribute('src'), u));
      });
      Array.prototype.forEach.call(sec.querySelectorAll('image'), function (e) {
        var h = e.getAttribute('xlink:href') || e.getAttribute('href');
        if (!h) return;
        h = abs(h, u);
        e.setAttributeNS('http://www.w3.org/1999/xlink', 'xlink:href', h);
        e.setAttribute('href', h);
      });
      Array.prototype.forEach.call(sec.querySelectorAll('a[href]'), function (a) {
        a.setAttribute('href', abs(a.getAttribute('href'), u));
      });
      // Wait for the book's CSS so the chapter appears styled and alignment is read correctly.
      return Promise.all(sheets).then(function () { return sec; });
    }).catch(function (err) {
      var sec = document.createElement('section');
      sec.className = 'ch';
      sec.setAttribute('data-i', i);
      var p = document.createElement('p');
      p.textContent = '[This section could not be displayed: ' + err.message + ']';
      sec.appendChild(p);
      return sec;
    });
  }

  /** Remember each paragraph's own alignment once, before any reader override applies. */
  function markAlign(sec) {
    var bl = blocks(sec);
    for (var k = 0; k < bl.length; k++) {
      var a = getComputedStyle(bl[k]).textAlign;
      if (a === 'justify' || a === 'left' || a === 'start' || a === '-webkit-auto' || a === 'auto') {
        bl[k].setAttribute('data-al', '');
      }
    }
  }

  function load(i, g0) {
    if (i < 0 || i >= spine.length) return Promise.resolve(null);
    if (secs[i]) return Promise.resolve(secs[i]);
    if (loading[i]) return loading[i];
    var pr = build(i).then(function (sec) {
      if (loading[i] === pr) delete loading[i];
      if (g0 !== gen) return null; // the reader jumped elsewhere meanwhile
      mutate(function () {
        var after = null, c = root.children;
        for (var k = 0; k < c.length; k++) {
          if (+c[k].getAttribute('data-i') > i) { after = c[k]; break; }
        }
        root.insertBefore(sec, after);
        markAlign(sec);
        secs[i] = sec;
      });
      return sec;
    });
    loading[i] = pr;
    return pr;
  }

  function fill() {
    if (filling || !ready) return;
    var c = root.children;
    if (!c.length) return;
    var H = window.innerHeight, first = c[0], last = c[c.length - 1];
    var fi = +first.getAttribute('data-i'), li = +last.getAttribute('data-i'), job = -1;
    if (li < spine.length - 1 && last.getBoundingClientRect().bottom < H * 3) job = li + 1;
    else if (fi > 0 && first.getBoundingClientRect().top > -H * 2) job = fi - 1;
    if (job < 0) { trim(); return; }
    filling = true;
    var g0 = gen;
    load(job, g0).then(function () {
      filling = false;
      if (g0 === gen) fill();
    });
  }

  function trim() {
    var c = root.children;
    if (c.length <= MAX_SECS) return;
    var cur = secAt(1), ci = Array.prototype.indexOf.call(c, cur), H = window.innerHeight;
    var first = c[0], last = c[c.length - 1];
    var victim = ci > c.length - 1 - ci ? first : last;
    if (victim === cur) return;
    var r = victim.getBoundingClientRect();
    if (victim === first && r.bottom > -3 * H) return;
    if (victim === last && r.top < 4 * H) return;
    mutate(function () {
      root.removeChild(victim);
      delete secs[+victim.getAttribute('data-i')];
    });
  }

  // ------------------------------------------------------------------ position

  function blocks(sec) {
    if (sec._b) return sec._b;
    var all = sec.querySelectorAll(BLOCK), out = [];
    for (var k = 0; k < all.length; k++) if (!all[k].querySelector(BLOCK)) out.push(all[k]);
    return (sec._b = out);
  }

  function secAt(y) {
    var c = root.children;
    for (var k = 0; k < c.length; k++) if (c[k].getBoundingClientRect().bottom > y) return c[k];
    return c[c.length - 1] || null;
  }

  function blockAt(bl, y, hint) {
    var n = bl.length, k = Math.min(Math.max(hint | 0, 0), n - 1), r;
    while (k > 0) {
      r = bl[k].getBoundingClientRect();
      if (r.height > 0 && r.top <= y) break;
      k--;
    }
    while (k < n - 1) {
      r = bl[k].getBoundingClientRect();
      if (r.height > 0 && r.bottom > y) break;
      k++;
    }
    return k;
  }

  /** What is at the top of the screen right now. */
  function where() {
    var sec = secAt(1);
    if (!sec) return null;
    var s = +sec.getAttribute('data-i'), bl = blocks(sec), b = -1, el = sec;
    if (bl.length) {
      b = blockAt(bl, 1, sec._h);
      sec._h = b;
      el = bl[b];
    }
    var r = el.getBoundingClientRect(), sr = sec.getBoundingClientRect();
    var o = r.height > 0 ? Math.min(1, Math.max(0, -r.top / r.height)) : 0;
    var f = sr.height > 0 ? Math.min(1, Math.max(0, -sr.top / sr.height)) : 0;
    return { s: s, b: b, o: o, g: (cum[s] + f * sizes[s]) / total, el: el, top: r.top };
  }

  function report(now) {
    clearTimeout(posTimer);
    var go = function () {
      if (!ready) return;
      var p = where();
      if (!p) return;
      var t = (p.el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 140);
      var j = JSON.stringify({ s: p.s, b: p.b, o: +p.o.toFixed(4), g: +p.g.toFixed(5), t: t });
      if (j !== lastSent) { lastSent = j; A.pos(j); }
    };
    if (now) go(); else posTimer = setTimeout(go, 350);
  }

  /** Run a layout-changing function while keeping the paragraph at the top in place. */
  function mutate(fn) {
    var p = ready ? where() : null;
    fn();
    if (pin) { applyPin(); return; }
    if (p && p.el.isConnected) {
      var d = p.el.getBoundingClientRect().top - p.top;
      if (Math.abs(d) >= 1) window.scrollBy(0, d);
    }
  }

  function place(el, o) {
    var r = el.getBoundingClientRect();
    window.scrollTo(0, window.scrollY + r.top + o * r.height);
  }
  function applyPin() {
    if (pin && pin.el.isConnected) place(pin.el, pin.o);
  }

  function findId(sec, id) {
    if (!id) return null;
    var q = CSS.escape(id);
    return sec.querySelector('[id="' + q + '"]') || sec.querySelector('[name="' + q + '"]');
  }

  function jump(s, locate) {
    s = Math.max(0, Math.min(spine.length - 1, s | 0));
    gen++;
    var g0 = gen;
    pin = null;
    var go = function (sec) {
      if (!sec || g0 !== gen) return;
      pin = locate(sec);
      place(pin.el, pin.o);
      ready = true;
      report(true);
      fill();
    };
    if (secs[s]) { go(secs[s]); return; }
    ready = false;
    filling = false;
    root.textContent = '';
    secs = {};
    loading = {};
    window.scrollTo(0, 0);
    load(s, g0).then(go);
  }

  // ------------------------------------------------------------------ API used by the app

  var R = window.R = {
    goTo: function (s, b, o) {
      jump(s, function (sec) {
        var bl = blocks(sec);
        if (b >= 0 && b < bl.length) return { el: bl[b], o: o || 0 };
        return { el: sec, o: b < 0 ? (o || 0) : 0 };
      });
    },
    goFrac: function (g) {
      var x = Math.max(0, Math.min(1, g)) * total, s = 0;
      while (s < spine.length - 1 && cum[s + 1] <= x) s++;
      var f = Math.min(0.999, (x - cum[s]) / sizes[s]);
      jump(s, function (sec) { return { el: sec, o: f }; });
    },
    goSection: function (s, frag) {
      jump(s, function (sec) {
        var el = findId(sec, frag);
        return el ? { el: el, o: 0 } : { el: sec, o: 0 };
      });
    },
    apply: function (s) {
      S = s;
      mutate(function () { userStyle.textContent = css(S); });
      report(false);
    },
    page: function (dir) {
      pin = null;
      window.scrollBy({ top: dir * (window.innerHeight - S.size * S.lh * 2), behavior: 'smooth' });
    },
    back: function () {
      if (!linkHistory.length) return false;
      var p = linkHistory.pop();
      A.linked(linkHistory.length);
      R.goTo(p.s, p.b, p.o);
      return true;
    },
    flush: function () { report(true); }
  };

  // ------------------------------------------------------------------ events

  var raf = 0;
  window.addEventListener('scroll', function () {
    if (raf) return;
    raf = requestAnimationFrame(function () {
      raf = 0;
      if (!ready) return;
      lastP = where();
      fill();
      report(false);
    });
  }, { passive: true });

  window.addEventListener('touchstart', function () { pin = null; }, { passive: true });

  window.addEventListener('resize', function () {
    if (pin) applyPin();
    else if (lastP && lastP.el.isConnected) place(lastP.el, lastP.o);
  });

  // Late-loading pictures and fonts: keep the target paragraph put after a jump.
  document.addEventListener('load', function () { if (pin) applyPin(); }, true);
  if (document.fonts) document.fonts.addEventListener('loadingdone', function () { if (pin) applyPin(); });

  document.addEventListener('click', function (e) {
    var a = e.target.closest ? e.target.closest('a[href]') : null;
    if (a) {
      e.preventDefault();
      var u;
      try { u = new URL(a.getAttribute('href'), location.href); } catch (x) { return; }
      if (u.origin !== location.origin) return;
      var path = decodeURIComponent(u.pathname.slice(1));
      var s = spine.indexOf(path);
      if (s < 0) s = lower.indexOf(path.toLowerCase());
      if (s < 0) return;
      var p = where();
      if (p) { linkHistory.push({ s: p.s, b: p.b, o: p.o }); A.linked(linkHistory.length); }
      R.goSection(s, u.hash ? decodeURIComponent(u.hash.slice(1)) : null);
      return;
    }
    var sel = window.getSelection();
    if (sel && String(sel).length) return;
    A.tap();
  });

  // Selection -> app (for the dictionary / translator)
  var selTimer = 0, lastSel = '';
  document.addEventListener('selectionchange', function () {
    clearTimeout(selTimer);
    selTimer = setTimeout(function () {
      var t = String(window.getSelection() || '').trim();
      if (t === lastSel) return;
      lastSel = t;
      if (A.selected) A.selected(t);
    }, 450);
  });

  // ------------------------------------------------------------------ start

  userStyle.textContent = css(S);
  var p0 = cfg.pos;
  if (p0 && p0.s >= 0 && p0.s < spine.length) R.goTo(p0.s, p0.b, p0.o);
  else R.goFrac(0);
})();
