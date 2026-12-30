/* DEMUSIC+ — injected after dm_inject.js: long-press a song in a list to open the download window. */
(function () {
  if (window.__dmExtraInjected) return;
  window.__dmExtraInjected = true;
  function songOf(el) {
    for (var n = el; n && n !== document.body; n = n.parentElement) {
      var t = (n.tagName || '').toLowerCase();
      if (t.indexOf('list-item') >= 0 || t.indexOf('video-renderer') >= 0) {
        var a = n.querySelector && n.querySelector('a[href*="watch?v="]');
        if (!a) return null;
        var m = (a.getAttribute('href') || '').match(/[?&]v=([A-Za-z0-9_-]{11})/);
        if (!m) return null;
        var tEl = n.querySelector('.title, yt-formatted-string.title');
        var title = tEl ? (tEl.textContent || '').trim() : (a.textContent || '').trim();
        return { id: m[1], title: title.slice(0, 120) };
      }
    }
    return null;
  }
  var timer = null;
  document.addEventListener('touchstart', function (e) {
    if (e.touches.length !== 1) return;
    var inf = songOf(e.target);
    if (!inf) return;
    var t = e.touches[0], sx = t.clientX, sy = t.clientY;
    clearTimeout(timer);
    var mv = function (ev) {
      var tt = ev.touches[0];
      if (Math.abs(tt.clientX - sx) > 12 || Math.abs(tt.clientY - sy) > 12) clearTimeout(timer);
    };
    var up = function () {
      clearTimeout(timer);
      document.removeEventListener('touchmove', mv, true);
      document.removeEventListener('touchend', up, true);
    };
    document.addEventListener('touchmove', mv, { passive: true, capture: true });
    document.addEventListener('touchend', up, { passive: true, capture: true });
    timer = setTimeout(function () {
      try { navigator.vibrate && navigator.vibrate(14); } catch (_) {}
      try { if (window.DmExtra) DmExtra.holdDownload(JSON.stringify(inf)); } catch (_) {}
    }, 550);
  }, { passive: true, capture: true });
  // Tapping the page's own play/pause button also arms the watchdog
  document.addEventListener('pointerdown', function (e) {
    try {
      for (var n = e.target; n && n !== document.body; n = n.parentElement) {
        var cl = typeof n.className === 'string' ? n.className : '';
        var id = n.id || '';
        if (cl.indexOf('play-pause') >= 0 || id.indexOf('play-pause') >= 0) {
          if (window.DmExtra) DmExtra.playPressed();
          return;
        }
      }
    } catch (_) {}
  }, true);
})();
