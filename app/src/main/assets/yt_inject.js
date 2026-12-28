/* TV Nhà — script chèn vào youtube.com/tv
 * - Chặn quảng cáo: lọc dữ liệu quảng cáo ngay khi YouTube đọc JSON (cách làm giống TizenTube)
 * - Ẩn Shorts: bỏ các kệ / ô Shorts
 * - SponsorBlock: tự tua qua đoạn tài trợ
 */
(function () {
  if (window.__tvnhaLoaded) return;
  window.__tvnhaLoaded = true;
  var cfg = window.__TVNHA__ || { adBlock: true, hideShorts: true, sponsorBlock: false, hq: false, tv: true };
  var isTvUi = cfg.tv !== false; // false = điện thoại (m.youtube.com)

  // ---------- Khai báo định dạng video giống tivi thật (Cobalt) ----------
  // YouTube TV hỏi khả năng giải mã kèm tham số (width, eotf, ...) và cài "câu hỏi bẫy"
  // (width=99999, eotf=catavision...). WebView trả lời "có" cho tất cả nên YouTube báo
  // "video format is not supported". Ở đây trả lời như một tivi 1080p thật.
  (function patchCodecs() {
    if (!isTvUi) return; // chỉ cần cho giao diện TV
    if (!window.MediaSource || !MediaSource.isTypeSupported) return;
    var orig = MediaSource.isTypeSupported.bind(MediaSource);
    var MAX_W = 1920, MAX_H = 1080, MAX_FPS = 60;

    function check(type) {
      var parts = String(type).split(';');
      var mime = parts[0].trim().toLowerCase();
      var codecs = '';
      for (var i = 1; i < parts.length; i++) {
        var kv = parts[i].split('=');
        var k = (kv[0] || '').trim().toLowerCase();
        var v = (kv.slice(1).join('=') || '').trim().replace(/^"|"$/g, '').toLowerCase();
        if (k === 'codecs') { codecs = v; continue; }
        var n = parseFloat(v);
        switch (k) {
          case 'width': if (!(n > 0 && n <= MAX_W)) return false; break;
          case 'height': if (!(n > 0 && n <= MAX_H)) return false; break;
          case 'framerate': if (!(n > 0 && n <= MAX_FPS)) return false; break;
          case 'bitrate': if (!(n > 0 && n <= 40000000)) return false; break;
          case 'channels': if (!(n > 0 && n <= 2)) return false; break;
          case 'eotf': if (v !== 'bt709') return false; break;          // không nhận HDR
          case 'cryptoblockformat': if (v !== 'subsample') return false; break;
          case 'decode-to-texture': if (v !== 'true' && v !== 'false') return false; break;
          case 'experimental': if (v !== 'allowed') return false; break;
          case 'tunnelmode': if (v !== 'false') return false; break;
          default: break;
        }
      }
      // Bỏ AV1 (ít tivi box giải mã bằng phần cứng) và VP9 10-bit/HDR
      if (/av01/.test(codecs)) return false;
      if (/vp09\.0[23]/.test(codecs)) return false;
      // Mặc định chỉ dùng H.264 (mọi thiết bị đều phát mượt). Bật "chất lượng cao" để dùng VP9.
      if (!cfg.hq && (/vp9|vp09|vp8/.test(codecs) || mime === 'video/webm')) return false;
      return orig(codecs ? mime + '; codecs="' + codecs + '"' : mime);
    }

    MediaSource.isTypeSupported = function (type) {
      try { return check(type); } catch (e) { return false; }
    };
  })();

  // ---------- Bản di động (m.youtube.com): ẩn bằng CSS ----------
  if (!isTvUi) {
    var css = '';
    if (cfg.adBlock) css +=
      'ytm-promoted-sparkles-web-renderer,ytm-promoted-video-renderer,ad-slot-renderer,ytm-companion-ad-renderer,' +
      'ytm-statement-banner-renderer,.ytm-promoted-sparkles-text-search-renderer,ytm-ad-slot-renderer{display:none!important}';
    if (cfg.hideShorts) css +=
      'ytm-reel-shelf-renderer,ytm-shorts-lockup-view-model,ytm-shorts-lockup-view-model-v2,' +
      'ytm-rich-section-renderer:has(ytm-reel-shelf-renderer),ytm-rich-section-renderer:has(ytm-shorts-lockup-view-model),' +
      'ytm-video-with-context-renderer:has(a[href^="/shorts/"]),ytm-pivot-bar-item-renderer:has(.pivot-shorts),' +
      'ytm-chip-cloud-chip-renderer:has([aria-label="Shorts"]){display:none!important}';
    var addStyle = function () {
      var root = document.head || document.documentElement;
      if (!root) return false;
      var st = document.createElement('style');
      st.id = 'tvnha-style';
      st.textContent = css;
      root.appendChild(st);
      return true;
    };
    if (css && !addStyle()) document.addEventListener('DOMContentLoaded', addStyle);
  }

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
      if (SKIP[k]) continue;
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

  // Nhánh lớn không bao giờ chứa quảng cáo / Shorts: không duyệt cho đỡ tốn thời gian
  var SKIP = { streamingData: 1, storyboards: 1, captions: 1, microformat: 1, frameworkUpdates: 1,
    responseContext: 1, trackingParams: 1, attestation: 1, heartbeatParams: 1 };
  // Có từ khoá mới cần duyệt cây (so chuỗi gốc rất nhanh, duyệt cây mới chậm)
  var MARK = /adPlacements|adSlot|playerAds|adBreakHeartbeat|Masthead|promotedVideo|statementBanner|reel|shortsLockup|SHORT/;

  if (cfg.adBlock || cfg.hideShorts) {
    var origParse = JSON.parse;
    JSON.parse = function (text) {
      var r = origParse.apply(this, arguments);
      return (typeof text === 'string' && text.length > 200 && MARK.test(text)) ? safeClean(r) : r;
    };
    if (window.Response && Response.prototype.text) {
      // Đọc chữ rồi qua JSON.parse ở trên -> cũng được kiểm tra từ khoá trước
      Response.prototype.json = function () { return this.text().then(function (t) { return JSON.parse(t); }); };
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

  // ---------- Phát bằng trình phát của app (ExoPlayer, không quảng cáo) ----------
  // Mở trang xem video -> báo app (app đọc link thật rồi mở trình phát); trong lúc đó giữ video web dừng.
  // App không mở được thì gọi __tvnhaRelease() để video web phát như thường.
  var nat = { id: null, hold: false };
  function handOff(v) {
    if (!cfg.native || !window.TVNhaLoad || !TVNhaLoad.watch) return;
    var id = /watch/.test(location.href) ? currentVideoId() : null;
    if (!id) { nat.id = null; nat.hold = false; return; }
    if (id !== nat.id) { nat.id = id; nat.hold = true; TVNhaLoad.watch(id); }
    if (nat.hold && v && !v.paused) v.pause();
  }
  window.__tvnhaRelease = function () {
    nat.hold = false;
    var v = document.querySelector('video');
    if (v) { var p = v.play(); if (p && p.catch) p.catch(function () {}); }
  };

  setInterval(function () {
    // Bản di động: mở link Shorts thì chuyển sang trình phát thường
    if (!isTvUi && cfg.hideShorts) {
      var sm = location.pathname.match(/^\/shorts\/([\w-]{11})/);
      if (sm) location.replace('/watch?v=' + sm[1]);
    }
    var v = document.querySelector('video');
    try { handOff(v); } catch (e) {}
    if (!v) return;
    try { skipAdFallback(v); } catch (e) {}
    try { updateSponsor(v); } catch (e) {}
  }, 500);
})();

/* Báo cho app biết video đang chờ tải hay đã chạy, để hiện / ẩn vòng xoay "đang tải". */
(function () {
  if (window.__tvnhaLoad || !window.TVNhaLoad) return;
  window.__tvnhaLoad = true;
  function on(names, v) {
    names.forEach(function (n) {
      document.addEventListener(n, function (e) {
        if (e.target && e.target.tagName === 'VIDEO') try { TVNhaLoad.set(v); } catch (_) {}
      }, true);
    });
  }
  on(['loadstart', 'waiting', 'seeking'], true);
  on(['playing', 'canplay', 'pause', 'ended', 'error', 'abort', 'emptied'], false);
})();
