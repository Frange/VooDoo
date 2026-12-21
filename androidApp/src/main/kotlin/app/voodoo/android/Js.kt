package app.voodoo.android

/** Scripts inyectados en cada página. */
object Js {
    // Solo selectores muy específicos de redes publicitarias: nada genérico que pueda esconder paneles legítimos.
    private val hideSelectors = listOf(
        "ins.adsbygoogle", ".adsbygoogle", "[id^='google_ads']", "[id^='div-gpt-ad']",
        "[id^='taboola-']", "[id^='outbrain_']",
        "iframe[src*='doubleclick.net']", "iframe[src*='googlesyndication.com']",
        "iframe[src*='exoclick.com']", "iframe[src*='popads.net']",
        "a[href*='exoclick.com']", "a[href*='juicyads.com']",
        "[data-ad-slot]", "[data-ad-client]", "[data-google-query-id]", "iframe[id^='google_ads_iframe']",
        "[id^='dfp-ad']", "[id^='gpt-ad']", "[id^='ad-slot']", "[id^='adslot']",
        "iframe[src*='adservice.google']", "iframe[src*='adnxs.com']", "iframe[src*='taboola.com']", "iframe[src*='outbrain.com']",
        "iframe[src*='adsterra']", "iframe[src*='propellerads']", "iframe[src*='mgid.com']", "iframe[src*='criteo']",
        "[class*='taboola']", "[class*='outbrain']", "[id*='taboola']", "[id*='outbrain']",
        "a[href*='doubleclick.net/']", "a[href*='googleadservices.com']", "a[href*='adsterra']",
    ).joinToString(",")

    fun build(
        blockPopups: Boolean, hideAds: Boolean, hidden: Map<String, List<String>> = emptyMap(),
        unprotected: List<String> = emptyList(),
    ): String = """
(function(){
  if (window.__voo) return; window.__voo = 1;
  // El puente se busca en cada uso: puede no existir aún cuando arranca el script.
  function B(){ return window.VooDooBridge; }
  var hn0 = location.hostname.replace(/^www\./, '');
  var OFF = ${org.json.JSONArray(unprotected)}.some(function(d){ return hn0 === d || hn0.endsWith('.' + d); });
  // Diagnóstico: ante un error JS no capturado, se registra el trozo de código de la web que falló.
  try {
    var srcSeen = {}, srcN = 0, _f = window.fetch;
    var srcReport = function(err){
      try {
        if (!err || !err.stack || srcN >= 4) return;
        var m = /(https?:\/\/[^\s)]+?):(\d+):(\d+)/.exec(err.stack);
        if (!m || srcSeen[m[0]]) return;
        srcSeen[m[0]] = 1; srcN++;
        var name = m[1].split('/').pop().split('?')[0], c = +m[3];
        _f.call(window, m[1]).then(function(r){ return r.text(); }).then(function(t){
          var line = t.split('\n')[m[2] - 1] || '';
          console.error('VOO-SRC ' + name + ':' + m[2] + ':' + c + ' >>> ' + line.substring(Math.max(0, c - 220), c + 120));
        }).catch(function(){});
      } catch(x){}
    };
    window.addEventListener('unhandledrejection', function(e){ srcReport(e.reason); });
    window.addEventListener('error', function(e){ srcReport(e.error); });
  } catch(e){}
  function send(u, k){
    try {
      if (!u || /^(blob:|data:|javascript:)/i.test(u)) return;
      B().report(new URL(u, location.href).href, k || '', document.title || '');
    } catch(e){}
  }
  var VIDEO_RE = /\.(m3u8|mp4|webm|mov|m4v|mkv)(\?|#|$)|[?&=\/]m3u8\b/i;
  function scan(){
    try {
      document.querySelectorAll('video, video source, audio source').forEach(function(e){
        var u = e.currentSrc || e.src; if (u) send(u, 'dom');
      });
    } catch(e){}
  }
  try { setInterval(scan, 2000); } catch(e){}
  try {
    var of = window.fetch;
    if (of) window.fetch = function(a){
      try { var u = (typeof a === 'string') ? a : (a && a.url); if (u && VIDEO_RE.test(u)) send(u, 'fetch'); } catch(e){}
      return of.apply(this, arguments);
    };
    var ox = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function(m, u){
      try { if (u && VIDEO_RE.test(String(u))) send(String(u), 'xhr'); } catch(e){}
      return ox.apply(this, arguments);
    };
  } catch(e){}
  ${if (blockPopups) """
  if (!OFF) try {
    var _open = window.open;
    var LOGIN = /(^|\.)(accounts\.google\.com|appleid\.apple\.com|facebook\.com|login\.microsoftonline\.com|login\.live\.com|github\.com|discord\.com|twitter\.com|x\.com|paypal\.com|steamcommunity\.com|twitch\.tv|id\.twitch\.tv|linkedin\.com)$/;
    var root = function(h){ return h.split('.').slice(-2).join('.'); };
    window.open = function(u){
      try {
        if (B().popupAllowed()) return _open.apply(window, arguments);
        var active = navigator.userActivation && navigator.userActivation.isActive;
        if (active && u) {
          var h = new URL(u, location.href).hostname;
          // Ventana pedida tras un clic real, del mismo sitio o de un proveedor de login conocido: se permite.
          if (root(h) === root(location.hostname) || LOGIN.test(h)) { B().expect(); return _open.apply(window, arguments); }
        }
        B().popup(String(u || ''));
      } catch(e){}
      return null;
    };
  } catch(e){}""" else ""}
  ${if (hideAds) """
  // Muchas webs llaman a gtag()/ga()/fbq() en el mismo manejador que abre sus paneles: si no existen,
  // el error corta el código y el panel no se abre. Se definen versiones vacías (y se ejecutan sus callbacks).
  if (!OFF) try {
    var noop = function(){};
    var runCb = function(a){
      for (var i = 0; i < a.length; i++) {
        var x = a[i];
        try {
          if (typeof x === 'function') x();
          else if (x && typeof x.event_callback === 'function') x.event_callback();
          else if (x && typeof x.eventCallback === 'function') x.eventCallback();
        } catch(e){}
      }
    };
    window.dataLayer = window.dataLayer || [];
    window.gtag = window.gtag || function(){ runCb(arguments); };
    window.ga = window.ga || function(){ runCb(arguments); };
    window.fbq = window.fbq || noop;
    window._gaq = window._gaq || { push: function(a){ if (typeof a === 'function') { try { a(); } catch(e){} } } };
    window.adsbygoogle = window.adsbygoogle || { push: noop, loaded: true };
    if (!window.googletag) {
      var self = new Proxy(function(){}, {
        get: function(t, k){ if (k === Symbol.toPrimitive) return function(){ return ''; }; if (k === 'then') return undefined; return self; },
        apply: function(){ return self; }
      });
      window.googletag = self;
    }
  } catch(e){}""" else ""}
  if (!OFF) try {
    var RULES = ${org.json.JSONObject(hidden.mapValues { org.json.JSONArray(it.value) }).toString()};
    var hn = location.hostname.replace(/^www\./, ''), sels = [];
    for (var k in RULES) { if (hn === k || hn.endsWith('.' + k)) sels = sels.concat(RULES[k]); }
    if (sels.length) {
      var css2 = sels.map(function(s){ return s + '{display:none !important}'; }).join('\n') + '\n[data-voo-c]{display:none !important}';
      var add2 = function(){
        if (document.getElementById('__voo_css2')) return;
        var st = document.createElement('style'); st.id = '__voo_css2'; st.textContent = css2;
        (document.head || document.documentElement).appendChild(st);
      };
      if (document.documentElement) add2();
      var SKIP = {SCRIPT:1, STYLE:1, NOSCRIPT:1, LINK:1, META:1};
      // "Nuestro" = oculto por una regla del usuario o colapsado por nosotros. Lo que oculta la propia web
      // (menús o paneles cerrados) NO cuenta: si no, su contenedor quedaría oculto y el panel nunca se abriría.
      var ours = function(c){
        if (c.hasAttribute('data-voo-c')) return true;
        for (var i = 0; i < sels.length; i++) { try { if (c.matches(sels[i])) return true; } catch(x){} }
        return false;
      };
      var empty = function(p){
        var i, any = false;
        for (i = 0; i < p.children.length; i++) {
          var c = p.children[i];
          if (SKIP[c.tagName]) continue;
          if (!ours(c)) return false;
          any = true;
        }
        for (i = 0; i < p.childNodes.length; i++) {
          var n = p.childNodes[i];
          if (n.nodeType === 3 && n.textContent.trim()) return false;
        }
        return any;
      };
      // Al ocultar algo, los contenedores que se quedan vacíos también se ocultan (sin hueco). Es reversible:
      // si la web añade contenido después, el contenedor vuelve a mostrarse.
      var run = function(){
        try { add2(); } catch(x){}
        try {
          [].slice.call(document.querySelectorAll('[data-voo-c]')).reverse().forEach(function(p){
            if (!empty(p)) p.removeAttribute('data-voo-c');
          });
        } catch(x){}
        sels.forEach(function(s){
          try {
            document.querySelectorAll(s).forEach(function(e){
              var p = e.parentElement;
              while (p && p !== document.body && p !== document.documentElement && empty(p)) {
                p.setAttribute('data-voo-c', ''); p = p.parentElement;
              }
            });
          } catch(x){}
        });
      };
      var timer = null;
      var sched = function(){ clearTimeout(timer); timer = setTimeout(run, 250); };
      document.addEventListener('DOMContentLoaded', function(){
        add2(); run();
        try { new MutationObserver(sched).observe(document.documentElement, {childList: true, subtree: true}); } catch(x){}
      });
      window.addEventListener('load', run);
    }
  } catch(e){}
  ${if (hideAds) """
  if (!OFF) try {
    var css = "${hideSelectors.replace("\"", "\\\"")}{display:none !important}";
    var add = function(){
      if (document.getElementById('__voo_css')) return;
      var s = document.createElement('style'); s.id = '__voo_css'; s.textContent = css;
      (document.head || document.documentElement).appendChild(s);
    };
    if (document.documentElement) add();
    document.addEventListener('DOMContentLoaded', add);
  } catch(e){}""" else ""}
})();
"""

    /**
     * Selector de elementos con selección múltiple: tocar marca/desmarca. Vista previa = oculta los marcados
     * (y los contenedores que queden vacíos) para ver cómo quedaría. Kotlin guarda con __vooPickCommit().
     */
    const val PICKER = """
(function(){
  if (window.__vooPickStop) window.__vooPickStop(false);
  var sel = new Map(), previewing = false, changed = [], last = null, trail = [];
  var SKIP = {SCRIPT:1, STYLE:1, NOSCRIPT:1, LINK:1, META:1};
  // Selector lo más estable posible: sin clases generadas (css-1x2y3z), sin estados (open, active) y sin posiciones
  // salvo que no quede otro remedio, para que siga valiendo en otras páginas de la misma web.
  function stableClass(c){
    return /^[a-zA-Z_-][\w-]*${'$'}/.test(c) && c.length < 40 && !/\d{3,}/.test(c) &&
      !/^(css|sc|jsx|styled|emotion|svelte|astro)[-_]?[A-Za-z0-9]{4,}${'$'}/.test(c) &&
      !/^[A-Za-z0-9]{1,2}[_-][A-Za-z0-9]{5,}${'$'}/.test(c) &&
      !/(^|[-_])(active|open|opened|show|shown|hidden|visible|selected|focus|focused|hover|loading|loaded|disabled|collapsed|expanded|is-[a-z]+)(${'$'}|[-_])/i.test(c);
  }
  function esc(v){ return v.replace(/["\\]/g, function(m){ return '\\' + m; }); }
  function uniq(sel, el){ try { var l = document.querySelectorAll(sel); return l.length === 1 && l[0] === el; } catch(e){ return false; } }
  function cssPath(el){
    var tag = el.tagName.toLowerCase(), s, i;
    if (el.id && !/\d{4,}/.test(el.id)) { s = '#' + CSS.escape(el.id); if (uniq(s, el)) return s; }
    var attrs = ['data-testid', 'data-test', 'data-qa', 'data-component', 'data-section', 'aria-label', 'role', 'name'];
    for (i = 0; i < attrs.length; i++) {
      var v = el.getAttribute(attrs[i]);
      if (v && v.length < 60) { s = tag + '[' + attrs[i] + '="' + esc(v) + '"]'; if (uniq(s, el)) return s; }
    }
    // Cadena de ancestros, de dentro hacia fuera, hasta que el selector apunte solo a este elemento.
    var parts = [], cur = el, n = 0;
    while (cur && cur.nodeType === 1 && cur !== document.body && cur !== document.documentElement && n < 8) {
      var t = cur.tagName.toLowerCase();
      var cls = [].filter.call(cur.classList, stableClass).slice(0, 3);
      var part = t + (cls.length ? '.' + cls.map(CSS.escape).join('.') : '');
      if (cur.id && !/\d{4,}/.test(cur.id) && document.querySelectorAll('#' + CSS.escape(cur.id)).length === 1) part = '#' + CSS.escape(cur.id);
      parts.unshift(part);
      var cand = parts.join(' > ');
      if (uniq(cand, el) && /[.#\[]/.test(cand)) return cand;
      // ¿Hermanos con el mismo aspecto? Se distingue por posición solo si hace falta.
      var p = cur.parentElement;
      if (p) {
        var same = [].filter.call(p.children, function(c){ return c.tagName === cur.tagName && part === c.tagName.toLowerCase() + (cls.length ? '.' + [].filter.call(c.classList, stableClass).slice(0, 3).map(CSS.escape).join('.') : ''); });
        if (same.length > 1 && part[0] !== '#') { parts[0] = part + ':nth-of-type(' + ([].filter.call(p.children, function(c){ return c.tagName === cur.tagName; }).indexOf(cur) + 1) + ')'; }
      }
      if (uniq(parts.join(' > '), el) && /[.#\[]/.test(parts.join(' > '))) return parts.join(' > ');
      cur = p; n++;
    }
    return parts.join(' > ') || tag;
  }
  // Alcance "toda la web": identifica el elemento por lo que lo hace ser él mismo (la imagen, el enlace, el iframe) o,
  // si no la tiene, por su clase estable, SIN posiciones ni ancestros. Así vale en cualquier página del sitio.
  var scopeSite = true;
  function pathOf(u){ try { var a = new URL(u, location.href); return a.pathname; } catch(e){ return ''; } }
  function siteSel(el){
    var tag = el.tagName.toLowerCase(), s, v;
    if (tag === 'img' || tag === 'source' || tag === 'video' || tag === 'iframe') {
      v = el.currentSrc || el.getAttribute('src') || el.getAttribute('data-src') || el.getAttribute('poster') || '';
      var pth = pathOf(v);
      if (pth && pth.length > 6) {
        var attr = el.getAttribute('src') ? 'src' : (el.getAttribute('data-src') ? 'data-src' : 'poster');
        s = tag + '[' + attr + '*="' + esc(pth) + '"]'; if (okSite(s, el)) return s;
      }
    }
    if (tag === 'a' && el.getAttribute('href') && el.getAttribute('href') !== '#' && !/^javascript:/i.test(el.getAttribute('href'))) {
      var hp = pathOf(el.getAttribute('href'));
      if (hp && hp.length > 3) { s = 'a[href*="' + esc(hp) + '"]'; if (okSite(s, el)) return s; }
    }
    if (el.id && !/\d{4,}/.test(el.id)) { s = '#' + CSS.escape(el.id); if (okSite(s, el)) return s; }
    var cls = [].filter.call(el.classList, stableClass).slice(0, 3);
    if (cls.length) { s = tag + '.' + cls.map(CSS.escape).join('.'); if (okSite(s, el)) return s; }
    var attrs = ['data-testid', 'data-test', 'data-qa', 'data-component', 'aria-label', 'role', 'name'];
    for (var i = 0; i < attrs.length; i++) {
      v = el.getAttribute(attrs[i]);
      if (v && v.length < 60) { s = tag + '[' + attrs[i] + '="' + esc(v) + '"]'; if (okSite(s, el)) return s; }
    }
    if (tag.indexOf('-') > 0 && okSite(tag, el)) return tag; // elemento propio de la web (p. ej. ytm-xxx)
    return cssPath(el); // sin nada estable: el selector preciso
  }
  // Válido si apunta a este elemento y no es disparatadamente amplio.
  function okSite(s, el){
    try { var l = document.querySelectorAll(s); return l.length >= 1 && l.length <= 60 && [].indexOf.call(l, el) >= 0; } catch(e){ return false; }
  }
  function chosen(el){ return scopeSite ? siteSel(el) : sel.get(el); }
  function targets(){
    var out = [];
    sel.forEach(function(p, el){
      if (!scopeSite) { out.push(el); return; }
      try { [].forEach.call(document.querySelectorAll(siteSel(el)), function(x){ if (out.indexOf(x) < 0) out.push(x); }); } catch(e){ out.push(el); }
    });
    return out;
  }
  function outline(el, on){
    if (on) { if (el.__vo === undefined) el.__vo = el.style.outline; el.style.outline = '3px solid #ff3b6b'; }
    else { el.style.outline = el.__vo || ''; el.__vo = undefined; }
  }
  var gone = new Set();
  function hide(el){
    changed.push([el, el.style.getPropertyValue('display'), el.style.getPropertyPriority('display')]);
    el.style.setProperty('display', 'none', 'important');
    gone.add(el);
  }
  function collapse(p){
    while (p && p !== document.body && p !== document.documentElement) {
      var vis = false, txt = false, i;
      for (i = 0; i < p.children.length; i++) {
        var c = p.children[i];
        if (SKIP[c.tagName]) continue;
        if (!gone.has(c)) { vis = true; break; }
      }
      for (i = 0; i < p.childNodes.length; i++) {
        var n = p.childNodes[i];
        if (n.nodeType === 3 && n.textContent.trim()) { txt = true; break; }
      }
      if (vis || txt) break;
      hide(p); p = p.parentElement;
    }
  }
  function handler(e){
    e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
    if (previewing) return;
    var el = e.target;
    if (!el || el === document.documentElement || el === document.body) return;
    if (sel.has(el)) { outline(el, false); sel.delete(el); last = null; trail = []; }
    else { sel.set(el, cssPath(el)); outline(el, true); last = el; trail = []; }
    window.VooDooBridge.picked(sel.size);
  }
  // Subir al contenedor padre del último elemento tocado (varias veces seguidas = abuelo, fila entera...).
  window.__vooPickUp = function(){
    if (previewing || !last || !sel.has(last)) return sel.size;
    var p = last.parentElement;
    while (p && sel.has(p)) p = p.parentElement;
    if (!p || p === document.body || p === document.documentElement) return sel.size;
    outline(last, false); sel.delete(last);
    trail.push(last);
    sel.set(p, cssPath(p)); outline(p, true); last = p;
    p.scrollIntoView({block: 'nearest', inline: 'nearest'});
    return sel.size;
  };
  // Volver al nivel anterior (hijo) si me he pasado subiendo.
  window.__vooPickDown = function(){
    if (previewing || !last || !trail.length) return sel.size;
    var c = trail.pop();
    outline(last, false); sel.delete(last);
    sel.set(c, cssPath(c)); outline(c, true); last = c;
    return sel.size;
  };
  window.__vooPickPreview = function(on){
    if (on === previewing) return;
    previewing = on;
    if (on) {
      sel.forEach(function(s, el){ outline(el, false); });
      var tg = targets();
      tg.forEach(function(el){ hide(el); });
      tg.forEach(function(el){ collapse(el.parentElement); });
    } else {
      for (var i = changed.length - 1; i >= 0; i--) {
        var c = changed[i];
        if (c[1]) c[0].style.setProperty('display', c[1], c[2]); else c[0].style.removeProperty('display');
      }
      changed = []; gone.clear();
      sel.forEach(function(s, el){ outline(el, true); });
    }
  };
  window.__vooPickCommit = function(){
    var a = [];
    sel.forEach(function(p, el){ var c = chosen(el); if (a.indexOf(c) < 0) a.push(c); });
    return JSON.stringify(a);
  };
  // Cambia el alcance (true = toda la web, false = solo este) y devuelve cuántos elementos se ocultarían.
  window.__vooPickScope = function(site){
    var was = previewing;
    if (was) window.__vooPickPreview(false);
    scopeSite = !!site;
    var n = targets().length;
    if (was) window.__vooPickPreview(true);
    return n;
  };
  window.__vooPickCount = function(){ return targets().length; };
  window.__vooPickStop = function(keep){
    if (!keep && previewing) window.__vooPickPreview(false);
    if (!previewing) sel.forEach(function(s, el){ outline(el, false); });
    ['click', 'auxclick', 'submit'].forEach(function(t){ document.removeEventListener(t, handler, true); });
    window.__vooPickStop = null;
  };
  ['click', 'auxclick', 'submit'].forEach(function(t){ document.addEventListener(t, handler, true); });
})();
"""

    /** Describe qué cubre la pantalla (capas grandes, modales, estado de html/body) para diagnosticar bloqueos. */
    const val ANALYZE = """
(function(){
  var out = [], W = innerWidth, H = innerHeight;
  function d(el){
    var s = getComputedStyle(el), r = el.getBoundingClientRect();
    var cls = (typeof el.className === 'string' && el.className) ? '.' + el.className.trim().split(/\s+/).slice(0, 3).join('.') : '';
    return el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + cls +
      ' pos=' + s.position + ' z=' + s.zIndex + ' disp=' + s.display + ' vis=' + s.visibility + ' op=' + s.opacity +
      ' bg=' + s.backgroundColor + ' pe=' + s.pointerEvents + ' ov=' + s.overflow +
      ' size=' + Math.round(r.width) + 'x' + Math.round(r.height) + '@' + Math.round(r.left) + ',' + Math.round(r.top) +
      ' kids=' + el.children.length;
  }
  try {
    out.push('VISTA ' + W + 'x' + H + ' dpr=' + devicePixelRatio + ' zoom=' + (window.visualViewport ? visualViewport.scale : 1));
    var mv = document.querySelector('meta[name=viewport]');
    out.push('META_VIEWPORT ' + (mv ? mv.getAttribute('content') : '(no hay)') + '  screen=' + screen.width + 'x' + screen.height +
      '  scroll=' + document.documentElement.scrollWidth + 'x' + document.documentElement.scrollHeight +
      (window.visualViewport ? '  vv=' + Math.round(visualViewport.width) + 'x' + Math.round(visualViewport.height) + '@' + Math.round(visualViewport.offsetLeft) + ',' + Math.round(visualViewport.offsetTop) : ''));
    out.push('HTML ' + d(document.documentElement));
    out.push('BODY ' + d(document.body));
    var all = document.body.getElementsByTagName('*'), n = 0;
    for (var i = 0; i < all.length && n < 12; i++) {
      var el = all[i], s = getComputedStyle(el);
      if ((s.position === 'fixed' || s.position === 'absolute' || el.tagName === 'DIALOG') && s.display !== 'none') {
        var r = el.getBoundingClientRect();
        if (r.width * r.height > W * H * 0.15) { out.push('CAPA ' + d(el)); n++; }
      }
    }
    var m = document.querySelectorAll('[class*=modal],[class*=popup],[class*=overlay],[class*=backdrop],[class*=dialog],[role=dialog],dialog');
    for (var j = 0; j < m.length && j < 14; j++) out.push('MODAL ' + d(m[j]));
    var pts = [[0.5, 0.5], [0.5, 0.25], [0.5, 0.75]];
    pts.forEach(function(p){ var t = document.elementFromPoint(W * p[0], H * p[1]); if (t) out.push('EN ' + Math.round(p[0] * 100) + '%,' + Math.round(p[1] * 100) + '% ' + d(t)); });
    // Elementos que se salen de la pantalla (posible causa de "cortado"): primeros 8 más anchos que la vista.
    var wide = 0;
    for (var k = 0; k < all.length && wide < 8; k++) {
      var rr = all[k].getBoundingClientRect(), ss = getComputedStyle(all[k]);
      if (ss.display !== 'none' && rr.width > 0 && (rr.right > W + 4 || rr.left < -4)) { out.push('FUERA ' + d(all[k])); wide++; }
    }
    out.push('IFRAMES ' + document.querySelectorAll('iframe').length + '  DIALOG_ABIERTOS ' + document.querySelectorAll('dialog[open]').length);
  } catch(e){ out.push('ERROR analizando: ' + e.message); }
  return JSON.stringify(out);
})()
"""
}
