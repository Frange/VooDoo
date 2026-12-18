package app.voodoo.android

/** Scripts inyectados en cada página. */
object Js {
    private val hideSelectors = listOf(
        "ins.adsbygoogle", ".adsbygoogle", "[id^='google_ads']", "[id^='div-gpt-ad']", "[id*='taboola']",
        "[class*='outbrain']", "iframe[src*='doubleclick']", "iframe[src*='googlesyndication']",
        "iframe[src*='exoclick']", "iframe[src*='popads']", "a[href*='exoclick.com']", "a[href*='juicyads.com']",
        "[class*='ad-banner']", "[class*='adbox']", "[id*='ad-container']", "[data-ad]", "[data-ad-slot]",
    ).joinToString(",")

    fun build(blockPopups: Boolean, hideAds: Boolean, hidden: Map<String, List<String>> = emptyMap()): String = """
(function(){
  if (window.__voo) return; window.__voo = 1;
  var B = window.VooDooBridge;
  function send(u, k){
    try {
      if (!u || /^(blob:|data:|javascript:)/i.test(u)) return;
      B.report(new URL(u, location.href).href, k || '', document.title || '');
    } catch(e){}
  }
  var VIDEO_RE = /\.(m3u8|mp4|webm|mov|m4v|mkv)(\?|#|$)/i;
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
  try {
    window.open = function(u){
      try {
        var active = navigator.userActivation && navigator.userActivation.isActive;
        if (active && u && new URL(u, location.href).host === location.host) { location.href = u; }
        else { B.popup(String(u || '')); }
      } catch(e){}
      return null;
    };
  } catch(e){}""" else ""}
  try {
    var RULES = ${org.json.JSONObject(hidden.mapValues { org.json.JSONArray(it.value) }).toString()};
    var hn = location.hostname.replace(/^www\./, ''), sels = [];
    for (var k in RULES) { if (hn === k || hn.endsWith('.' + k)) sels = sels.concat(RULES[k]); }
    if (sels.length) {
      var css2 = sels.map(function(s){ return s + '{display:none !important}'; }).join('\n');
      var add2 = function(){
        if (document.getElementById('__voo_css2')) return;
        var s = document.createElement('style'); s.id = '__voo_css2'; s.textContent = css2;
        (document.head || document.documentElement).appendChild(s);
      };
      if (document.documentElement) add2();
      document.addEventListener('DOMContentLoaded', add2);
    }
  } catch(e){}
  ${if (hideAds) """
  try {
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

    /** Selector de elementos: el usuario toca un bloque y se resalta; Kotlin recibe el selector CSS. */
    const val PICKER = """
(function(){
  if (window.__vooPickStop) window.__vooPickStop();
  var last = null;
  function sel(el){
    if (el.id && document.querySelectorAll('#' + CSS.escape(el.id)).length === 1) return '#' + CSS.escape(el.id);
    var path = [];
    while (el && el.nodeType === 1 && el !== document.body) {
      var s = el.tagName.toLowerCase();
      if (el.id) { path.unshift(s + '#' + CSS.escape(el.id)); break; }
      var cls = [].slice.call(el.classList).filter(function(c){ return /^[a-zA-Z_-][\w-]*$/.test(c) && c.length < 30; }).slice(0, 2);
      if (cls.length) s += '.' + cls.map(CSS.escape).join('.');
      var p = el.parentElement;
      if (p) {
        var same = [].filter.call(p.children, function(c){ return c.tagName === el.tagName; });
        if (same.length > 1) s += ':nth-of-type(' + (same.indexOf(el) + 1) + ')';
      }
      path.unshift(s); el = p;
      if (path.length >= 4) break;
    }
    return path.join(' > ');
  }
  function clear(){ if (last) { last.style.outline = last.__vooOutline || ''; last = null; } }
  function handler(e){
    e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
    var el = e.target; if (!el || el === document.documentElement || el === document.body) return;
    clear(); last = el; el.__vooOutline = el.style.outline; el.style.outline = '3px solid #ff3b6b';
    var d = el.tagName.toLowerCase() + (el.className && typeof el.className === 'string' ? '.' + el.className.trim().split(/\s+/).slice(0, 2).join('.') : '');
    window.VooDooBridge.pick(sel(el), d);
  }
  ['click', 'auxclick', 'submit'].forEach(function(t){ document.addEventListener(t, handler, true); });
  window.__vooPickStop = function(){
    clear();
    ['click', 'auxclick', 'submit'].forEach(function(t){ document.removeEventListener(t, handler, true); });
    window.__vooPickStop = null;
  };
})();
"""
}
