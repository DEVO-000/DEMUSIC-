/* DEMUSIC+ — injected into music.youtube.com. Single source of truth.
 * Native side talks to us through window.DmNative / window.DmExtra (JavascriptInterface). */
(function () {
  if (window.__dmInjected) return;
  window.__dmInjected = true;

  // === 1) Ads are cut from page data before the player sees them ===
  var K = ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams', 'adBreaks', 'adSlotsData'];
  function cut(o) {
    if (o && typeof o === 'object') {
      var walk = function (n, depth) {
        if (!n || typeof n !== 'object' || depth > 14) return;
        if (Array.isArray(n)) { for (var i = 0; i < n.length; i++) walk(n[i], depth + 1); return; }
        for (var k in n) {
          if (K.indexOf(k) >= 0) { try { delete n[k]; } catch (_) {} }
          else walk(n[k], depth + 1);
        }
      };
      walk(o, 0);
    }
    return o;
  }
  try { var P = JSON.parse; JSON.parse = function () { return cut(P.apply(this, arguments)); }; } catch (_) {}
  try { var J = Response.prototype.json; Response.prototype.json = function () { return J.apply(this, arguments).then(cut); }; } catch (_) {}

  // === 2) CSS: hide ads / "open in app" / pull-to-refresh pill ===
  try {
    var style = document.createElement('style');
    style.textContent = [
      'html,body,body *:not(input):not(textarea):not([contenteditable="true"]):not([contenteditable=""]){-webkit-user-select:none!important;user-select:none!important;-webkit-touch-callout:none!important;-webkit-tap-highlight-color:transparent!important}',
      'input,textarea,[contenteditable="true"],[contenteditable=""]{-webkit-user-select:text!important;user-select:text!important}',
      'a,button,[role="button"]{touch-action:manipulation!important}',
      '.dm-ptr-pill{position:fixed;top:14px;left:50%;transform:translate(-50%,-76px);z-index:2147483645;width:44px;height:44px;border-radius:50%;background:rgba(18,18,20,0.94);border:1px solid rgba(255,255,255,0.14);box-shadow:0 6px 22px rgba(0,0,0,0.35);display:flex;align-items:center;justify-content:center;pointer-events:none;opacity:0;transition:transform 0.28s cubic-bezier(0.22,1,0.36,1),opacity 0.2s ease}',
      '.dm-ptr-arc{width:26px;height:26px;display:flex;align-items:center;justify-content:center}',
      '.dm-ptr-arc svg{width:26px;height:26px;display:block;color:#ffffff}',
      '.dm-ptr-spin .dm-ptr-arc svg{animation:dmPtrSpin 0.72s linear infinite;transform-origin:50% 50%}',
      '@keyframes dmPtrSpin{to{transform:rotate(360deg)}}',
      '@media (prefers-color-scheme: light){.dm-ptr-pill{background:rgba(250,250,252,0.97);border-color:rgba(0,0,0,0.08)}.dm-ptr-arc svg{color:#1f6feb}}',
      'ytm-promoted-sparkles-web-renderer,ytm-promoted-sparkles-text-search-renderer,',
      'ytm-companion-ad-renderer,ytm-companion-slot,ytm-promoted-video-renderer,',
      'ytm-banner-promo-renderer,ytm-ad-slot-renderer,ytd-ad-slot-renderer,ad-slot-renderer,',
      'ytm-rich-item-renderer:has(ad-slot-renderer),ytm-rich-item-renderer:has(ytm-promoted-video-renderer),',
      'ytm-rich-section-renderer:has(ytm-promoted-sparkles-web-renderer),',
      'ytm-mealbar-promo-renderer,ytm-promo-renderer,ytm-statement-banner-renderer,ytm-upsell-dialog-renderer,',
      'ytmusic-mealbar-promo-renderer,ytmusic-promo-renderer,ytmusic-statement-banner-renderer,',
      'ytmusic-upsell-dialog-renderer,ytm-banner-promo-renderer,ytmusic-banner-promo-renderer,',
      '.ad-showing .ytp-ad-overlay-container,.ytp-ad-module,.ytp-ad-overlay-container,.video-ads,#masthead-ad,',
      '.open-app-button,.mobile-topbar-header-open-app{display:none!important;visibility:hidden!important;height:0!important;pointer-events:none!important}',
      'a[href^="intent:"],a[href^="vnd.youtube:"],a[href^="youtube:"],a[href^="youtubemusic:"],',
      'a[href*="play.google.com/store/apps/details?id=com.google.android.apps.youtube.music"],',
      'a[href*="play.google.com/store/apps/details?id=com.google.android.youtube"]{display:none!important}'
    ].join('');
    document.head.appendChild(style);
  } catch (_) {}

  // === 3) Text filter: "open/continue in app" banners, Premium upsell ===
  var PROMO_HOSTS = 'ytm-mealbar-promo-renderer, ytm-promo-renderer, ytm-statement-banner-renderer, ytm-upsell-dialog-renderer, ytm-banner-promo-renderer, ytmusic-mealbar-promo-renderer, ytmusic-promo-renderer, ytmusic-statement-banner-renderer, ytmusic-upsell-dialog-renderer, ytmusic-banner-promo-renderer, .cbox, tp-yt-paper-dialog';
  function hideAppButtons() {
    document.querySelectorAll('button, a, ytm-button-renderer, ytmusic-button-renderer, yt-button-renderer').forEach(function (el) {
      try {
        var t = (el.textContent || el.getAttribute('aria-label') || '').toLowerCase();
        if (!t) return;
        var host = el.closest(PROMO_HOSTS) || el;
        if (
          t.indexOf('открыть в приложении') >= 0 || t.indexOf('в приложении youtube') >= 0 || t.indexOf('youtube music в приложении') >= 0 ||
          t.indexOf('скачать приложение') >= 0 || t.indexOf('открыть приложение') >= 0 || t.indexOf('использовать приложение') >= 0 ||
          t.indexOf('продолжить в приложении') >= 0 || t.indexOf('продолжите в приложении') >= 0 || t.indexOf('продолжение в приложении') >= 0 ||
          t.indexOf('откройте приложение') >= 0 || t.indexOf('установите приложение') >= 0 || t.indexOf('open app') >= 0 ||
          t.indexOf('use the app') >= 0 || t.indexOf('get the app') >= 0 || t.indexOf('continue in the app') >= 0 ||
          t.indexOf('try the app') >= 0 || t.indexOf('download the app') >= 0
        ) {
          host.style.setProperty('display', 'none', 'important');
        } else if (
          el.closest('ytm-mealbar-promo-renderer, ytm-promo-renderer, ytm-statement-banner-renderer, ytm-upsell-dialog-renderer, ytmusic-mealbar-promo-renderer, ytmusic-promo-renderer, ytmusic-upsell-dialog-renderer, ytm-banner-promo-renderer, ytmusic-banner-promo-renderer, .cbox') &&
          (t.indexOf('premium') >= 0 || t.indexOf('без рекламы') >= 0 || t.indexOf('оформить') >= 0 || t.indexOf('подписка') >= 0)
        ) {
          host.style.setProperty('display', 'none', 'important');
        }
      } catch (_) {}
    });
  }
  hideAppButtons();
  new MutationObserver(function () { hideAppButtons(); }).observe(document.documentElement, { childList: true, subtree: true });

  // === 4) Auto-skip video ads ===
  setInterval(function () {
    try {
      var p = document.querySelector('.ad-showing');
      if (p) {
        var v = p.querySelector('video');
        if (v && isFinite(v.duration)) v.currentTime = v.duration;
        var b = document.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,.ytp-skip-ad-button-slot button');
        if (b) b.click();
      }
    } catch (_) {}
  }, 300);

  // === 5) Page always "visible" (background playback) ===
  try {
    Object.defineProperty(document, 'hidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(document, 'visibilityState', { get: function () { return 'visible'; }, configurable: true });
    Object.defineProperty(document, 'webkitHidden', { get: function () { return false; }, configurable: true });
    var blockVis = function (e) { e.stopImmediatePropagation(); };
    document.addEventListener('visibilitychange', blockVis, true);
    document.addEventListener('webkitvisibilitychange', blockVis, true);
    window.addEventListener('pagehide', blockVis, true);
    window.addEventListener('blur', blockVis, true);
  } catch (_) {}

  // === 6) Title / artist / liked (page MediaSession first) ===
  function __dmTitle() {
    try { var ms = navigator.mediaSession; if (ms && ms.metadata && ms.metadata.title) return ms.metadata.title; } catch (_) {}
    var pb = document.querySelector('ytmusic-player-bar');
    if (pb) {
      var t = pb.querySelector('.content-info-wrapper .yt-formatted-string.title, yt-formatted-string.title');
      if (t) return t.textContent.trim();
    }
    return document.title.replace(/\s*[-–]\s*YouTube(\s+Music)?\s*$/, '');
  }
  function __dmCleanA(s) { try { s = (s || '').replace(/\s*-\s*Topic$/i, '').replace(/\s*-\s*VEVO$/i, '').trim(); } catch (_) {} return s; }
  // The artist must never be the song title: every candidate is compared with the title first.
  function __dmArtistOk(c) {
    c = __dmCleanA(c);
    if (!c || c.length < 2 || c.length > 90) return '';
    var t = (__dmTitle() || '').toLowerCase().replace(/\s+/g, ' ').trim();
    var c2 = c.toLowerCase().replace(/\s+/g, ' ').trim();
    if (!t) return c;
    if (c2 === t) return '';                                   // YouTube repeats the title when the artist is unknown
    if (c2.indexOf(t + ' - ') === 0 || c2.indexOf(t + ' — ') === 0) return c.substring(c2.indexOf(t) + t.length + 2).trim() || '';
    return c;
  }
  function __dmArtist() {
    try { var ms = navigator.mediaSession; if (ms && ms.metadata && ms.metadata.artist) { var a0 = __dmArtistOk(ms.metadata.artist); if (a0) return a0; } } catch (_) {}
    try {
      var pb = document.querySelector('ytmusic-player-bar');
      if (pb) {
        // the player bar lists the artist as the first link of the subtitle, separated from the title by a dot
        var links = pb.querySelectorAll('.content-info-wrapper .subtitle a, .subtitle a');
        for (var li = 0; li < links.length; li++) {
          var a1 = __dmArtistOk(links[li].textContent);
          if (a1) return a1;
        }
        var st = pb.querySelector('.content-info-wrapper .subtitle, .subtitle');
        if (st) {
          var parts = (st.textContent || '').split(/[•·]/);
          for (var pi = 0; pi < parts.length; pi++) { var a2 = __dmArtistOk(parts[pi]); if (a2) return a2; }
        }
      }
    } catch (_) {}
    try {
      var pp = document.querySelector('ytmusic-player-page');
      if (pp) {
        var bls = pp.querySelectorAll('.byline a, [slot="by-line"] a, yt-formatted-string[slot="by-line"] a, .subtitle a');
        for (var bi = 0; bi < bls.length; bi++) { var a3 = __dmArtistOk(bls[bi].textContent); if (a3) return a3; }
      }
    } catch (_) {}
    try { var ipr = window.ytInitialPlayerResponse; if (ipr && ipr.videoDetails && ipr.videoDetails.author) { var a4 = __dmArtistOk(ipr.videoDetails.author); if (a4) return a4; } } catch (_) {}
    try {
      var mp = document.querySelector('#movie_player, ytm-player');
      if (mp && mp.getPlayerResponse) { var pr = mp.getPlayerResponse(); if (pr && pr.videoDetails && pr.videoDetails.author) { var a5 = __dmArtistOk(pr.videoDetails.author); if (a5) return a5; } }
    } catch (_) {}
    try {
      var dt = (document.title || '').replace(/\s*[-–—]\s*YouTube(\s+Music)?\s*$/i, '');
      var dx = dt.split(/\s+[-–—]\s+/);
      if (dx.length >= 2) { var a6 = __dmArtistOk(dx[0]); if (a6) return a6; }
    } catch (_) {}
    return '';
  }
  var LIKE_SELS = ['ytmusic-player-bar like-button-view-model button', 'ytmusic-player-bar ytm-like-button-renderer button', 'like-button-view-model button', 'ytm-like-button-renderer button', '#like-button',
    'button[aria-label*="Нравится" i]', 'button[aria-label*="Like" i]', 'button[aria-label*="Мне нравится" i]', 'button[aria-label*="Убрать" i]', 'button[aria-label*="Remove like" i]'];
  function __dmLikeBtn() {
    try {
      for (var i = 0; i < LIKE_SELS.length; i++) {
        var b = document.querySelector(LIKE_SELS[i]);
        if (b) return b;
      }
    } catch (e) {}
    return null;
  }
  function __dmLiked() {
    try {
      var b = __dmLikeBtn();
      if (!b) return null;
      var p = b.getAttribute('aria-pressed');
      if (p === 'true') return true;
      if (p === 'false') return false;
      var l = (b.getAttribute('aria-label') || '').toLowerCase();
      if (l.indexOf('не нравится') >= 0 || l.indexOf('убрать') >= 0 || l.indexOf('remove like') >= 0 || l.indexOf('unlike') >= 0) return true;
      if (l.indexOf('нравится') >= 0 || l.indexOf('like') >= 0) return false;
    } catch (e) {}
    return null;
  }
  function __dmVid() {
    var id = '';
    var mp = document.querySelector('#movie_player');
    if (mp && mp.getAttribute('data-video-id')) id = mp.getAttribute('data-video-id');
    if (!id) { var m = (location.search || '').match(/[?&]v=([A-Za-z0-9_-]{11})/); if (m) id = m[1]; }
    if (!id && window.__dmStreamId) id = window.__dmStreamId;
    return id || '';
  }
  window.__dmNow = function () {
    try {
      var id = __dmVid();
      if (!id) return null;
      return { id: id, title: __dmTitle().slice(0, 120), artist: __dmArtist().slice(0, 80), liked: __dmLiked() };
    } catch (_) { return null; }
  };

  // === 7) Player stream capture (for download: the same URL the player is playing) ===
  (function () {
    function dmId(u) { var m = (u || '').match(/[?&]id=([A-Za-z0-9_-]{11})/); return m ? m[1] : ''; }
    function dmClean(u) { return (u || '').split('&').filter(function (p) { return p && p.indexOf('range=') !== 0 && p.indexOf('rn=') !== 0 && p.indexOf('rbuf=') !== 0; }).join('&'); }
    window.__dmStreams = window.__dmStreams || {};
    function dmCap(u) {
      try {
        if (!u || u.indexOf('googlevideo.com/videoplayback') < 0) return;
        u = dmClean(u);
        var id = dmId(u);
        if (!id) return;
        var a = u.indexOf('mime=audio') >= 0;
        window.__dmStreamId = id;
        window.__dmStreams[id] = window.__dmStreams[id] || {};
        window.__dmStreams[id][a ? 'a' : 'v'] = u;
        if (window.DmNative && DmNative.stream) DmNative.stream((a ? 'a' : 'v') + '|' + id + '|' + u);
      } catch (_) {}
    }
    try { var dOf = window.fetch; if (dOf) window.fetch = function () { try { var i0 = arguments[0]; dmCap(i0 && i0.url ? i0.url : '' + i0); } catch (_) {} return dOf.apply(this, arguments); }; } catch (_) {}
    try { var dOo = XMLHttpRequest.prototype.open; XMLHttpRequest.prototype.open = function (m0, u0) { try { dmCap(u0); } catch (_) {} return dOo.apply(this, arguments); }; } catch (_) {}
    try {
      var dSd = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
      if (dSd && dSd.set) Object.defineProperty(HTMLMediaElement.prototype, 'src', { set: function (v) { try { dmCap(v); } catch (_) {} return dSd.set.call(this, v); }, get: dSd.get, configurable: true });
    } catch (_) {}
    try { var dSa = Element.prototype.setAttribute; Element.prototype.setAttribute = function (n0, v0b) { try { if (n0 === 'src') dmCap(v0b); } catch (_) {} return dSa.call(this, n0, v0b); }; } catch (_) {}
  })();

  // === 8) Album art rendered by the page (no network round-trip on the native side) ===
  function __dmBigger(u) {
    try {
      u = u.replace(/\/(default|mqdefault|sqdefault)\.jpg/, '/hqdefault.jpg');
      u = u.replace(/=w\d+-h\d+[^\/?=]*$/, '=w544-h544');
      u = u.replace(/([?&])w=\d+/, '$1w=544').replace(/([?&])h=\d+/, '$1h=544');
    } catch (_) {}
    return u;
  }
  // Crops dark letterbox bars and makes a square cover; returns JPEG data URL or ''.
  function __dmSquare(im) {
    try {
      var iw = im.naturalWidth, ih = im.naturalHeight;
      if (!iw || !ih) return '';
      var s = Math.min(iw, ih, 640);
      var c0 = document.createElement('canvas');
      c0.width = s; c0.height = Math.round(s * ih / iw);
      var x0 = c0.getContext('2d');
      x0.drawImage(im, 0, 0, c0.width, c0.height);
      var d = x0.getImageData(0, 0, c0.width, c0.height).data;
      // bounding box of non-dark pixels (sampled)
      var W = c0.width, H = c0.height, minX = W, maxX = -1, minY = H, maxY = -1, step = 2;
      for (var y = 0; y < H; y += step) {
        for (var x = 0; x < W; x += step) {
          var i = (y * W + x) * 4;
          var lum = 0.299 * d[i] + 0.587 * d[i + 1] + 0.114 * d[i + 2];
          if (lum > 28) { if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y; }
        }
      }
      if (maxX < 0) { minX = 0; maxX = W - 1; minY = 0; maxY = H - 1; }
      // ignore tiny dark borders (< 6%)
      if (minX < W * 0.06) minX = 0;
      if (maxX > W * 0.94) maxX = W - 1;
      if (minY < H * 0.06) minY = 0;
      if (maxY > H * 0.94) maxY = H - 1;
      var bw = maxX - minX + 1, bh = maxY - minY + 1;
      var side = Math.max(bw, bh);
      var cx = (minX + maxX) / 2, cy = (minY + maxY) / 2;
      var sx = Math.max(0, Math.min(W - side, cx - side / 2));
      var sy = Math.max(0, Math.min(H - side, cy - side / 2));
      if (side > W || side > H) { side = Math.min(W, H); sx = (W - side) / 2; sy = (H - side) / 2; }
      var OUT = 512;
      var c = document.createElement('canvas');
      c.width = OUT; c.height = OUT;
      var cx2 = c.getContext('2d');
      cx2.imageSmoothingQuality = 'high';
      cx2.drawImage(c0, sx, sy, side, side, 0, 0, OUT, OUT);
      return c.toDataURL('image/jpeg', 0.88);
    } catch (_) {}
    return '';
  }
  var __dmArtDone = '';    // vid for which art was already delivered
  var __dmArtBusy = false;
  function __dmArtLoad(key, urls, idx) {
    if (!urls[idx]) { __dmArtBusy = false; return; }
    var im = new Image();
    im.crossOrigin = 'anonymous';
    var done = false;
    var to = setTimeout(function () { if (!done) { done = true; __dmArtLoad(key, urls, idx + 1); } }, 9000);
    im.onload = function () {
      if (done) return; done = true; clearTimeout(to);
      var d = '';
      try { d = __dmSquare(im); } catch (_) {}
      __dmArtBusy = false;
      if (d && d.length > 400) {
        __dmArtDone = key;
        try { if (window.DmNative && DmNative.artData) DmNative.artData(key + '\n' + d.substring(d.indexOf(',') + 1)); } catch (_) {}
      } else {
        __dmArtLoad(key, urls, idx + 1);
      }
    };
    im.onerror = function () { if (done) return; done = true; clearTimeout(to); __dmArtLoad(key, urls, idx + 1); };
    im.src = urls[idx];
  }
  function __dmArt(vid, art) {
    try {
      var key = vid || art || '';
      if (!key || __dmArtDone === key || __dmArtBusy) return;
      var urls = [];
      if (art && art.indexOf('http') === 0 && art.indexOf('i.ytimg.com') < 0) urls.push(__dmBigger(art), art);
      if (vid) urls.push('https://i.ytimg.com/vi/' + vid + '/hqdefault.jpg', 'https://i.ytimg.com/vi/' + vid + '/mqdefault.jpg');
      if (!urls.length) return;
      __dmArtBusy = true;
      __dmArtLoad(key, urls, 0);
    } catch (_) { __dmArtBusy = false; }
  }

  // === 9) Player state -> native media notification ===
  function __dmTheme() {
    try { var t = document.documentElement.getAttribute('theme'); if (t) return t === 'dark'; } catch (_) {}
    try {
      var bg = getComputedStyle(document.body).backgroundColor || '';
      var m = bg.match(/\d+/g);
      if (m && m.length >= 3) return (0.299 * parseInt(m[0]) + 0.587 * parseInt(m[1]) + 0.114 * parseInt(m[2])) < 128;
    } catch (_) {}
    return null;
  }
  var __dmLast = '';
  function __dmReport() {
    try {
      var v = document.querySelector('#movie_player video, ytm-player video, .html5-video-player video, video');
      var title = __dmTitle();
      var artist = __dmArtist();
      var vid = __dmVid();
      var dur = (v && isFinite(v.duration) && v.duration > 0) ? Math.floor(v.duration * 1000) : 0;
      var pos = (v && isFinite(v.currentTime)) ? Math.floor(v.currentTime * 1000) : 0;
      var spd = (v && isFinite(v.playbackRate) && v.playbackRate > 0) ? v.playbackRate : 1.0;
      var art = '';
      try {
        var aw = navigator.mediaSession && navigator.mediaSession.metadata && navigator.mediaSession.metadata.artwork;
        if (aw && aw.length) { for (var k = aw.length - 1; k >= 0; k--) { if (aw[k] && aw[k].src) { art = aw[k].src; break; } } }
      } catch (_) {}
      if (!art) {
        try {
          var pb = document.querySelector('ytmusic-player-bar');
          var imA = pb && (pb.querySelector('img.image') || pb.querySelector('#thumbnail img') || pb.querySelector('img'));
          if (imA && imA.src && imA.src.indexOf('http') === 0) art = imA.src;
        } catch (_) {}
      }
      var playing = !!(v && !v.paused && !v.ended);
      var flow = !!(v && playing && v.readyState >= 3);
      var err = (v && v.error && v.error.code) ? v.error.code : 0;
      var dark = __dmTheme();
      var liked = __dmLiked();
      try { __dmArt(vid, art); } catch (_) {}
      var s = JSON.stringify({ has: !!v, playing: playing, flow: flow, err: err, title: title.slice(0, 120), artist: artist.slice(0, 80), vid: vid, art: art, dur: dur, pos: pos, spd: spd, dark: dark, liked: liked });
      if (s !== __dmLast) { __dmLast = s; if (window.DmNative) DmNative.mediaState(s); }
    } catch (_) {}
  }
  setInterval(__dmReport, 1000);
  ['play', 'pause', 'ended', 'loadedmetadata', 'canplay', 'waiting', 'stalled', 'error'].forEach(function (ev) {
    document.addEventListener(ev, function () { __dmReport(); }, true);
  });

  // === 10) Control from the notification / headset ===
  window.__dmVideo = function () { return document.querySelector('#movie_player video, ytm-player video, .html5-video-player video, video'); };
  window.__dmToggle = function () { var v = window.__dmVideo(); if (v) { if (v.paused) v.play().catch(function () {}); else v.pause(); } };
  window.__dmPlay = function () { var v = window.__dmVideo(); if (v) v.play().catch(function () {}); };
  window.__dmPause = function () { var v = window.__dmVideo(); if (v) v.pause(); };
  window.__dmSeek = function (ms) { var v = window.__dmVideo(); if (v) { try { v.currentTime = ms / 1000; } catch (_) {} } };
  window.__dmLike = function () { var b = __dmLikeBtn(); if (b) b.click(); };
  window.__dmNext = function () {
    var sels = ['ytmusic-player-bar tp-yt-paper-icon-button.next-button', 'ytmusic-player-bar .next-button', 'tp-yt-paper-icon-button.next-button', 'button[aria-label*="Следующий" i]', 'button[aria-label*="Next" i]', '.ytp-next-button'];
    for (var i = 0; i < sels.length; i++) { var b = document.querySelector(sels[i]); if (b) { b.click(); return; } }
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'MediaNextTrack' }));
  };
  window.__dmPrev = function () {
    var sels = ['ytmusic-player-bar tp-yt-paper-icon-button.previous-button', 'ytmusic-player-bar .previous-button', 'tp-yt-paper-icon-button.previous-button', 'button[aria-label*="Предыдущий" i]', 'button[aria-label*="Previous" i]'];
    for (var i = 0; i < sels.length; i++) { var b = document.querySelector(sels[i]); if (b) { b.click(); return; } }
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'MediaPreviousTrack' }));
  };
  // Recover a stalled player. Returns a hint for the native side:
  //  'ok' (playing), 'retry' (we re-issued play/load), 'reload' (page needs a reload), 'novideo'
  window.__dmKick = function () {
    try {
      var v = window.__dmVideo();
      if (!v) return 'novideo';
      if (!v.paused && v.readyState >= 3) return 'ok';
      if (v.error || v.networkState === 3) {
        try { v.load(); } catch (_) {}
        var p = v.play();
        if (p && p.catch) p.catch(function () {});
        return 'retry';
      }
      var p2 = v.play();
      if (p2 && p2.catch) p2.catch(function () {});
      return 'retry';
    } catch (_) {}
    return 'retry';
  };

  // === 11) Every real play() call notifies the native watchdog ===
  try {
    var dPlay = HTMLMediaElement.prototype.play;
    HTMLMediaElement.prototype.play = function () {
      try { if (window.DmExtra && DmExtra.playPressed) DmExtra.playPressed(); } catch (_) {}
      return dPlay.apply(this, arguments);
    };
  } catch (_) {}

  // === 12) Pull-to-refresh from the top (pill with arrow) ===
  (function () {
    var pill = null, sy = 0, pull = 0, active = false, fired = false, busy = false;
    var TH = 64;
    var pScroller = null;
    var findScroller = function (el) {
      try {
        for (var n = el; n && n !== document.body; n = n.parentElement) {
          var cs = getComputedStyle(n);
          if ((cs.overflowY === 'auto' || cs.overflowY === 'scroll') && n.scrollHeight > n.clientHeight + 4) return n;
        }
      } catch (_) {}
      try {
        var cands = document.querySelectorAll('ytm-app, ytmusic-app, #content, main, [role="main"]');
        for (var i = 0; i < cands.length; i++) {
          var n2 = cands[i];
          var cs2 = getComputedStyle(n2);
          if ((cs2.overflowY === 'auto' || cs2.overflowY === 'scroll') && n2.scrollHeight > n2.clientHeight + 4) return n2;
        }
      } catch (_) {}
      return null;
    };
    var topReached = function () {
      if (pScroller) { try { if (pScroller.scrollTop > 8) return false; } catch (_) {} }
      return (window.scrollY || document.documentElement.scrollTop || 0) <= 8;
    };
    var ensure = function () {
      if (pill && pill.isConnected) return pill;
      pill = document.createElement('div');
      pill.className = 'dm-ptr-pill';
      pill.innerHTML = '<div class="dm-ptr-arc"><svg viewBox="0 0 24 24" fill="currentColor"><path d="M17.65 6.35A7.96 7.96 0 0 0 12 4a8 8 0 1 0 7.73 10h-2.08A6 6 0 1 1 12 6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z"/></svg></div>';
      if (document.body) document.body.appendChild(pill);
      return pill;
    };
    var hide = function () {
      if (!pill) return;
      pill.classList.remove('dm-ptr-spin');
      pill.style.transition = 'transform 0.3s cubic-bezier(0.22,1,0.36,1), opacity 0.22s ease';
      pill.style.opacity = '0';
      pill.style.transform = 'translate(-50%, -76px)';
    };
    document.addEventListener('touchstart', function (e) {
      active = false; fired = false; pull = 0;
      if (busy || e.touches.length !== 1) return;
      if (document.fullscreenElement) return;
      pScroller = findScroller(e.target);
      if (!topReached()) return;
      var t = e.target;
      if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)) return;
      sy = e.touches[0].clientY;
      active = true;
    }, { passive: true, capture: true });
    document.addEventListener('touchmove', function (e) {
      if (!active || busy) return;
      if (e.touches.length !== 1 || !topReached()) { active = false; hide(); return; }
      var dy = e.touches[0].clientY - sy;
      if (dy <= 6) { pull = 0; hide(); return; }
      pull = Math.min(dy * 0.55, 108);
      var el = ensure();
      el.style.transition = 'none';
      var fade = Math.min(pull / TH, 1);
      el.style.opacity = String(0.25 + 0.75 * fade);
      el.style.transform = 'translate(-50%, ' + (pull - 60) + 'px)';
      var ar = el.firstChild; if (ar) { ar.style.transform = 'rotate(' + (pull * 5.6) + 'deg)'; }
      if (pull >= TH && !fired) {
        fired = true;
        try { navigator.vibrate && navigator.vibrate(14); } catch (_) {}
        try { if (window.DmNative && DmNative.haptic) DmNative.haptic(0); } catch (_) {}
      }
    }, { passive: true, capture: true });
    var finish = function () {
      if (!active) return;
      active = false;
      if (pull >= TH && !busy) {
        busy = true;
        var el = ensure();
        el.classList.add('dm-ptr-spin');
        el.style.transition = 'transform 0.26s cubic-bezier(0.22,1,0.36,1)';
        el.style.transform = 'translate(-50%, 16px)';
        var arf = el.firstChild; if (arf) { arf.style.transform = 'none'; }
        el.style.opacity = '1';
        setTimeout(function () { location.reload(); }, 240);
      } else { hide(); }
      pull = 0;
    };
    document.addEventListener('touchend', finish, { passive: true, capture: true });
    document.addEventListener('touchcancel', finish, { passive: true, capture: true });
  })();
  // === 8) Page-side download help: the same network path and cookies as playback ===
  (function () {
    function dmFmt(f) { return { itag: f.itag || 0, url: f.url || '', mime: f.mimeType || '', bitrate: f.averageBitrate || f.bitrate || 0, len: f.contentLength || 0 }; }
    function dmAudioOf(r) {
      var out = [];
      try {
        var sd = r && r.streamingData, arr = (sd && sd.adaptiveFormats) || [];
        for (var i = 0; i < arr.length; i++) { var f = arr[i]; if (f && f.url && (f.mimeType || '').indexOf('audio/') === 0) out.push(dmFmt(f)); }
      } catch (_) {}
      return out;
    }
    // Streams of the video that is (or was) loaded in the player, plus the URL captured from its requests.
    window.__dmStreamsInfo = function (id) {
      var o = { id: id, title: __dmTitle().slice(0, 120), artist: __dmArtist().slice(0, 80), audio: [], captured: '' };
      try {
        var p = document.querySelector('#movie_player, ytm-player #movie_player, ytm-player');
        var r = p && p.getPlayerResponse ? p.getPlayerResponse() : null;
        if (r && r.videoDetails && (!id || r.videoDetails.videoId === id)) {
          o.audio = dmAudioOf(r);
          if (!o.title && r.videoDetails.title) o.title = r.videoDetails.title;
          if (!o.artist && r.videoDetails.author) o.artist = r.videoDetails.author;
        }
      } catch (_) {}
      try {
        var s = window.__dmStreams && window.__dmStreams[id];
        if (s && s.a) {
          o.captured = s.a;
          var has = false;
          for (var i = 0; i < o.audio.length; i++) if (o.audio[i].url === s.a) has = true;
          if (!has) o.audio.push({ itag: 0, url: s.a, mime: 'audio/*', bitrate: 0, len: 0, captured: true });
        }
      } catch (_) {}
      return JSON.stringify(o);
    };
    // Asks YouTube from inside the page (the site's own client, the user's cookies) for any video.
    window.__dmResolve = function (reqId, videoId) {
      try {
        var cfg = window.ytcfg, ctx = cfg && cfg.get ? cfg.get('INNERTUBE_CONTEXT') : null, key = cfg && cfg.get ? cfg.get('INNERTUBE_API_KEY') : null, sts = cfg && cfg.get ? cfg.get('STS') : null;
        if (!ctx || !key) { DmNative.resolveResult(reqId, ''); return; }
        var body = { context: ctx, videoId: videoId, contentCheckOk: true, racyCheckOk: true };
        if (sts) body.playbackContext = { contentPlaybackContext: { signatureTimestamp: sts } };
        fetch('/youtubei/v1/player?key=' + key + '&prettyPrint=false', { method: 'POST', credentials: 'include', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
          .then(function (r) { return r.json(); })
          .then(function (j) {
            var o = { id: videoId, status: j.playabilityStatus && j.playabilityStatus.status, reason: j.playabilityStatus && j.playabilityStatus.reason,
              title: j.videoDetails && j.videoDetails.title, artist: j.videoDetails && j.videoDetails.author, audio: dmAudioOf(j), captured: '' };
            try { var s = window.__dmStreams && window.__dmStreams[videoId]; if (s && s.a) o.captured = s.a; } catch (_) {}
            DmNative.resolveResult(reqId, JSON.stringify(o));
          })
          .catch(function () { DmNative.resolveResult(reqId, ''); });
      } catch (_) { try { DmNative.resolveResult(reqId, ''); } catch (__) {} }
    };
    // Downloads a stream inside the page and hands the bytes to the app in 256 KB pieces.
    window.__dmFetchStream = function (jobId, url) {
      try {
        fetch(url, { credentials: 'include' }).then(function (r) {
          if (!r.ok) { DmNative.dlDone(jobId, false, 'HTTP ' + r.status); return; }
          DmNative.dlStart(jobId, +(r.headers.get('Content-Length') || 0));
          var reader = r.body.getReader(), buf = new Uint8Array(262144), n = 0, idx = 0;
          function b64(u) { var s = ''; for (var i = 0; i < u.length; i += 32768) s += String.fromCharCode.apply(null, u.subarray(i, Math.min(u.length, i + 32768))); return btoa(s); }
          function flush() { if (!n) return; DmNative.dlChunk(jobId, idx++, b64(buf.subarray(0, n))); n = 0; }
          function pump() {
            return reader.read().then(function (x) {
              if (x.done) { flush(); DmNative.dlDone(jobId, true, ''); return; }
              if (n + x.value.length > buf.length) { flush(); if (x.value.length > buf.length) buf = new Uint8Array(x.value.length); }
              buf.set(x.value, n); n += x.value.length;
              return pump();
            }).catch(function (e) { DmNative.dlDone(jobId, false, String(e)); });
          }
          pump();
        }).catch(function (e) { DmNative.dlDone(jobId, false, String(e)); });
      } catch (e) { try { DmNative.dlDone(jobId, false, String(e)); } catch (__) {} }
    };
  })();
  // === 9) Recording: every piece of sound the player hands to its media source is kept in memory ===
  // (the same bytes it plays — no request to YouTube is needed to save the song)
  (function () {
    var R = window.__dmRec = { vid: '', mime: '', chunks: [], bytes: 0, lastStart: -1, sb: null };
    function isSound(type) { return /^audio\//.test(type) || /mp4a|opus|vorbis/.test(type); }
    function reset(vid) { R.vid = vid || ''; R.mime = ''; R.chunks = []; R.bytes = 0; R.lastStart = -1; }
    function endOf(sb) { try { var b = sb.buffered; return b && b.length ? b.end(b.length - 1) : 0; } catch (_) { return 0; } }
    try {
      var MS = window.MediaSource;
      if (MS && MS.prototype && MS.prototype.addSourceBuffer) {
        var oAdd = MS.prototype.addSourceBuffer;
        MS.prototype.addSourceBuffer = function (type) {
          var sb = oAdd.apply(this, arguments);
          try { sb.__dmType = String(type); if (isSound(String(type))) sb.__dmSound = true; } catch (_) {}
          return sb;
        };
      }
      var SB = window.SourceBuffer;
      if (SB && SB.prototype && SB.prototype.appendBuffer) {
        var oAppend = SB.prototype.appendBuffer;
        SB.prototype.appendBuffer = function (data) {
          try {
            if (this.__dmSound) {
              var vid = window.__dmStreamId || '';
              if (vid && R.vid && vid !== R.vid) reset(vid);
              if (!R.vid) R.vid = vid;
              var start = endOf(this);
              // the player only moves forward; a smaller start means it is re-adding what we already have
              if (start + 0.25 >= R.lastStart) {
                if (!R.mime) R.mime = this.__dmType;
                var u = data instanceof ArrayBuffer ? new Uint8Array(data) : new Uint8Array(data.buffer || data);
                R.chunks.push({ start: start, data: u.slice(0) });
                R.bytes += u.length;
                R.lastStart = start;
                R.sb = this;
              }
            }
          } catch (_) {}
          return oAppend.apply(this, arguments);
        };
      }
    } catch (_) {}
    function duration() { try { var v = window.__dmVideo && __dmVideo(); return v && isFinite(v.duration) ? v.duration : 0; } catch (_) { return 0; } }
    function info(vid) {
      var dur = duration();
      var end = R.sb ? endOf(R.sb) : 0;
      return JSON.stringify({ vid: R.vid, mime: R.mime, bytes: R.bytes, n: R.chunks.length, dur: dur, end: end, start0: R.chunks.length ? R.chunks[0].start : -1,
        same: !vid || !R.vid || vid === R.vid });
    }
    window.__dmRecInfo = function (vid) { try { return info(vid); } catch (_) { return null; } };
    // hands the recorded sound to the app (same pieces as __dmFetchStream)
    window.__dmRecSend = function (jobId, vid) {
      try {
        if (vid && R.vid && vid !== R.vid) { DmNative.dlDone(jobId, false, 'запись другой песни'); return; }
        if (!R.chunks.length) { DmNative.dlDone(jobId, false, 'плеер ещё ничего не проиграл'); return; }
        R.chunks.sort(function (a, b) { return a.start - b.start; });
        var total = 0, i; for (i = 0; i < R.chunks.length; i++) total += R.chunks[i].data.length;
        DmNative.dlStart(jobId, total);
        var idx = 0, buf = new Uint8Array(262144), n = 0;
        function b64(u) { var s = ''; for (var k = 0; k < u.length; k += 32768) s += String.fromCharCode.apply(null, u.subarray(k, Math.min(u.length, k + 32768))); return btoa(s); }
        function flush() { if (!n) return; DmNative.dlChunk(jobId, idx++, b64(buf.subarray(0, n))); n = 0; }
        for (i = 0; i < R.chunks.length; i++) {
          var d = R.chunks[i].data, off = 0;
          while (off < d.length) {
            var take = Math.min(buf.length - n, d.length - off);
            buf.set(d.subarray(off, off + take), n); n += take; off += take;
            if (n === buf.length) flush();
          }
        }
        flush();
        DmNative.dlDone(jobId, true, '');
      } catch (e) { try { DmNative.dlDone(jobId, false, String(e)); } catch (_) {} }
    };
  })();
})();
