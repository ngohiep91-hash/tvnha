/* TV Nhà — script chèn vào youtube.com/tv
 * - Chặn quảng cáo: lọc dữ liệu quảng cáo ngay khi YouTube đọc JSON (cách làm giống TizenTube)
 * - Ẩn Shorts: bỏ các kệ / ô Shorts
 * - SponsorBlock: tự tua qua đoạn tài trợ
 */
(function () {
  if (window.__tvnhaLoaded) return;
  window.__tvnhaLoaded = true;
  var cfg = window.__TVNHA__ || { adBlock: true, hideShorts: true, sponsorBlock: true };

  // ---------- Lọc dữ liệu ----------
  function shouldDrop(it) {
    if (!it || typeof it !== 'object') return false;
    if (cfg.adBlock && (it.adSlotRenderer || it.tvMastheadRenderer || it.adSlotAndLayoutRenderer ||
        it.promotedVideoRenderer || it.statementBannerRenderer)) return true;
    if (cfg.hideShorts) {
      if (it.reelShelfRenderer || it.reelItemRenderer || it.shortsLockupViewModel) return true;
      var sh = it.shelfRenderer;
      if (sh && /SHORTS/i.test(sh.tvhtml5ShelfRendererType || '')) return true;
      var t = it.tileRenderer;
      if (t && /SHORT/i.test(t.contentType || '')) return true;
    }
    return false;
  }

  function clean(node, depth) {
    if (!node || typeof node !== 'object' || depth > 60) return;
    if (Array.isArray(node)) {
      for (var i = node.length - 1; i >= 0; i--) {
        if (shouldDrop(node[i])) node.splice(i, 1);
        else clean(node[i], depth + 1);
      }
      return;
    }
    if (cfg.adBlock) {
      if (node.adPlacements) node.adPlacements = [];
      if (node.adSlots) node.adSlots = [];
      if (node.playerAds) node.playerAds = [];
      if (node.adBreakHeartbeatParams) delete node.adBreakHeartbeatParams;
    }
    for (var k in node) {
      if (Object.prototype.hasOwnProperty.call(node, k)) {
        var v = node[k];
        if (v && typeof v === 'object') clean(v, depth + 1);
      }
    }
  }

  function safeClean(r) {
    try { if (r && typeof r === 'object') clean(r, 0); } catch (e) {}
    return r;
  }

  if (cfg.adBlock || cfg.hideShorts) {
    var origParse = JSON.parse;
    JSON.parse = function () { return safeClean(origParse.apply(this, arguments)); };
    if (window.Response && Response.prototype.json) {
      var origJson = Response.prototype.json;
      Response.prototype.json = function () { return origJson.apply(this, arguments).then(safeClean); };
    }
  }

  // ---------- Thông báo nhỏ trên màn hình ----------
  var toastEl = null, toastTimer = 0;
  function toast(msg) {
    if (!document.body) return;
    if (!toastEl) {
      toastEl = document.createElement('div');
      toastEl.style.cssText = 'position:fixed;right:48px;bottom:48px;z-index:2147483647;padding:12px 18px;' +
        'background:rgba(11,11,12,.85);color:#f2f2f2;font:500 20px/1.3 sans-serif;border-radius:12px;' +
        'transition:opacity .3s;opacity:0;pointer-events:none';
      document.body.appendChild(toastEl);
    }
    toastEl.textContent = msg;
    toastEl.style.opacity = '1';
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { toastEl.style.opacity = '0'; }, 2200);
  }

  // ---------- Dự phòng: nếu quảng cáo video vẫn lọt ----------
  function skipAdFallback(v) {
    if (!cfg.adBlock) return;
    var ad = document.querySelector('.ad-showing, .ytp-ad-player-overlay, .ytLrAdBadgeHost');
    if (ad && isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.5) {
      v.currentTime = v.duration;
    }
    var btn = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
    if (btn) btn.click();
  }

  // ---------- SponsorBlock ----------
  var sb = { id: null, segs: [] };
  var SB_CATS = encodeURIComponent('["sponsor","selfpromo","interaction"]');

  function currentVideoId() {
    var m = location.href.match(/[?&]v=([\w-]{11})/);
    return m ? m[1] : null;
  }

  function updateSponsor(v) {
    if (!cfg.sponsorBlock) return;
    var id = currentVideoId();
    if (id !== sb.id) {
      sb.id = id; sb.segs = [];
      if (id) {
        fetch('https://sponsor.ajay.app/api/skipSegments?videoID=' + id + '&categories=' + SB_CATS)
          .then(function (r) { return r.ok ? r.json() : []; })
          .then(function (d) {
            if (sb.id === id && Array.isArray(d)) sb.segs = d.map(function (x) { return x.segment; });
          })
          .catch(function () {});
      }
    }
    for (var i = 0; i < sb.segs.length; i++) {
      var s = sb.segs[i];
      if (v.currentTime >= s[0] && v.currentTime < s[1] - 0.3) {
        v.currentTime = s[1];
        toast('Đã bỏ qua đoạn tài trợ');
        break;
      }
    }
  }

  setInterval(function () {
    var v = document.querySelector('video');
    if (!v) return;
    try { skipAdFallback(v); } catch (e) {}
    try { updateSponsor(v); } catch (e) {}
  }, 500);
})();
