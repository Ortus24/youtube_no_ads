package com.vibecode.vibetube.adblock

import com.vibecode.vibetube.data.AppPreferences

/**
 * VibeTube v3.6 — FastSync Zero-Crash Script.
 * Fixes all 4 real-world bugs verified via Chrome DevTools Protocol against live m.youtube.com:
 * 1. Guarded document.documentElement === null at document-start (via instant MutationObserver)
 *    so styles, gestures, auto-unmute, and heartbeat NEVER abort on either Home or direct /watch.
 * 2. Zero .innerHTML assignments anywhere (uses createElementNS for SVGs) so YouTube's
 *    TrustedHTML CSP NEVER throws TypeError on header/collapse icons or lightweightTick.
 * 3. Safe fetch/JSON ad stripping covering /youtubei/v1/get_watch + /player + /next + /browse + /search,
 *    preserving resp.url, removing stale content-encoding/content-length headers, returning original
 *    Response when 0 ads stripped, and strictly protecting slimVideoMetadataSectionRenderer & Comments.
 * 4. Watch-page scroll-to-top, zero-overlap layout guard, scoped chip-bar hiding (keeps Comments
 *    sort chips intact), and self-healing fallback header if YouTube SPA ever omits metadata.
 */
object VibeScripts {

    fun buildDocumentStartScript(prefs: AppPreferences, isBehindBrowse: Boolean = false): String {
        val adBlock = prefs.adBlockEnabled
        val smoothT606 = prefs.t606SmoothMode
        val bgPlay = prefs.backgroundPlayEnabled
        val sponsorBlock = prefs.sponsorBlockEnabled
        val hideShorts = prefs.hideShortsEnabled

        return """
(function() {
  'use strict';
  if (window.top !== window.self) return;
  if (window.__VIBE_V36_INIT__) return;
  window.__VIBE_V36_INIT__ = true;

  const CFG = {
    adBlock: $adBlock,
    smoothT606: $smoothT606,
    bgPlay: $bgPlay,
    sponsorBlock: $sponsorBlock,
    hideShorts: $hideShorts,
    isBehindBrowse: $isBehindBrowse
  };

  function isWatchRoute() {
    return !CFG.isBehindBrowse && (window.location.pathname || '').startsWith('/watch');
  }

  function setHtmlClass(cls, on) {
    if (document.documentElement) {
      document.documentElement.classList.toggle(cls, !!on);
    }
  }

  if (isWatchRoute()) {
    setHtmlClass('vibe-on-watch', true);
  }

  function notifyAdBlocked(count) {
    try {
      if (window.VibeBridge && window.VibeBridge.onAdBlocked) {
        window.VibeBridge.onAdBlocked(count || 1);
      }
    } catch (_) {}
  }

  // TrustedHTML-safe SVG icon builder (never touches .innerHTML)
  function makeSvgIcon(pathDefs, size, strokeWidth) {
    const ns = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('width', String(size || 20));
    svg.setAttribute('height', String(size || 20));
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', String(strokeWidth || 2));
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    for (let i = 0; i < pathDefs.length; i++) {
      const p = document.createElementNS(ns, 'path');
      p.setAttribute('d', pathDefs[i]);
      svg.appendChild(p);
    }
    return svg;
  }

  // Latest videoDetails captured from player/get_watch responses for safety-net metadata recovery
  const videoMetaCache = Object.create(null);
  function captureVideoDetails(obj) {
    if (!obj || typeof obj !== 'object') return;
    try {
      if (Array.isArray(obj)) {
        for (let i = 0; i < obj.length; i++) captureVideoDetails(obj[i]);
        return;
      }
      const pr = obj.playerResponse || obj;
      const vd = pr && pr.videoDetails;
      if (vd && vd.videoId && vd.title) {
        videoMetaCache[vd.videoId] = {
          videoId: vd.videoId,
          title: String(vd.title || ''),
          author: String(vd.author || ''),
          viewCount: String(vd.viewCount || '')
        };
      }
    } catch (_) {}
  }

  // =========================================================================
  // 1. UNISOC T606 HARDWARE DECODER OPTIMIZER (Block software AV1)
  // =========================================================================
  if (CFG.smoothT606) {
    try {
      if (window.MediaSource && MediaSource.isTypeSupported) {
        const origIsType = MediaSource.isTypeSupported.bind(MediaSource);
        MediaSource.isTypeSupported = function(mimeType) {
          if (typeof mimeType === 'string') {
            const l = mimeType.toLowerCase();
            if (l.includes('av01') || l.includes('av1')) return false;
          }
          return origIsType(mimeType);
        };
      }
      if (navigator.mediaCapabilities && navigator.mediaCapabilities.decodingInfo) {
        const origDec = navigator.mediaCapabilities.decodingInfo.bind(navigator.mediaCapabilities);
        navigator.mediaCapabilities.decodingInfo = function(config) {
          try {
            const ct = config && config.video && config.video.contentType;
            if (typeof ct === 'string') {
              const l = ct.toLowerCase();
              if (l.includes('av01') || l.includes('av1')) {
                return Promise.resolve({ supported: false, smooth: false, powerEfficient: false });
              }
            }
            if (config && config.video && (config.video.height > 720 || config.video.framerate > 45)) {
              return Promise.resolve({ supported: true, smooth: false, powerEfficient: false });
            }
          } catch (_) {}
          return origDec(config);
        };
      }
    } catch (_) {}
  }

  // =========================================================================
  // 2. BACKGROUND PLAYBACK VISIBILITY SPOOF
  // =========================================================================
  if (CFG.bgPlay && !CFG.isBehindBrowse) {
    try {
      Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
      Object.defineProperty(document, 'webkitHidden', { get: () => false, configurable: true });
      Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
      Object.defineProperty(document, 'webkitVisibilityState', { get: () => 'visible', configurable: true });

      const origDocAdd = Document.prototype.addEventListener;
      Document.prototype.addEventListener = function(type, listener, options) {
        if (type === 'visibilitychange' || type === 'webkitvisibilitychange') return;
        return origDocAdd.call(this, type, listener, options);
      };
      const origWinAdd = Window.prototype.addEventListener;
      Window.prototype.addEventListener = function(type, listener, options) {
        if (type === 'pagehide' || type === 'visibilitychange') return;
        return origWinAdd.call(this, type, listener, options);
      };
    } catch (_) {}
  }

  // =========================================================================
  // 3. BEHIND-BROWSE MODE: INTERCEPT /watch TAPS & BLOCK INLINE PREVIEW PLAY
  // =========================================================================
  if (CFG.isBehindBrowse) {
    try {
      HTMLMediaElement.prototype.play = function() {
        try { this.pause(); } catch (_) {}
        return Promise.resolve();
      };
    } catch (_) {}

    function isWatchUrl(raw) {
      if (!raw || typeof raw !== 'string') return false;
      try {
        const u = new URL(raw, window.location.origin);
        return u.pathname === '/watch' && u.searchParams.has('v');
      } catch (_) {
        return raw.includes('/watch?v=');
      }
    }
    document.addEventListener('click', function(e) {
      const a = e.target && e.target.closest ? e.target.closest('a[href]') : null;
      if (!a) return;
      const href = a.getAttribute('href') || a.href;
      if (isWatchUrl(href)) {
        try {
          const full = new URL(href, window.location.origin).href;
          if (window.VibeBridge && window.VibeBridge.openVideoFromBehind) {
            e.preventDefault();
            e.stopPropagation();
            e.stopImmediatePropagation();
            window.VibeBridge.openVideoFromBehind(full);
          }
        } catch (_) {}
      }
    }, true);
  }

  // =========================================================================
  // 4. SAFE JSON AD STRIPPER (Strictly preserves Title, Channel & Comments!)
  // =========================================================================
  function isProtectedNode(item) {
    if (!item || typeof item !== 'object') return false;
    return !!(
      item.slimVideoMetadataSectionRenderer ||
      item.slimVideoInformationRenderer ||
      item.slimVideoActionBarRenderer ||
      item.slimOwnerRenderer ||
      item.videoMetadataCarouselViewModel ||
      item.commentsEntryPointHeaderRenderer ||
      item.engagementPanelSectionListRenderer
    );
  }

  function isAdNode(item) {
    if (!item || typeof item !== 'object') return false;
    if (isProtectedNode(item)) return false;
    return !!(
      item.adSlotRenderer ||
      item.promotedSparklesWebRenderer ||
      item.promotedVideoRenderer ||
      item.compactPromotedVideoRenderer ||
      item.displayAdRenderer ||
      item.statementBannerRenderer ||
      item.inFeedAdLayoutRenderer ||
      (item.richItemRenderer &&
        item.richItemRenderer.content &&
        (item.richItemRenderer.content.adSlotRenderer ||
          item.richItemRenderer.content.promotedSparklesWebRenderer))
    );
  }

  function stripAdsFromJson(obj) {
    if (!obj || typeof obj !== 'object') return 0;
    let stripped = 0;

    function walk(node) {
      if (!node || typeof node !== 'object') return;
      if (Array.isArray(node)) {
        for (let i = node.length - 1; i >= 0; i--) {
          const item = node[i];
          if (!item || typeof item !== 'object') continue;
          if (isAdNode(item)) {
            node.splice(i, 1);
            stripped++;
            continue;
          }
          // Walk children FIRST so Title/Channel/Comments inside itemSectionRenderer are preserved,
          // while individual adSlotRenderer children inside it are cleanly removed!
          const hadSectionContents =
            item.itemSectionRenderer &&
            Array.isArray(item.itemSectionRenderer.contents) &&
            item.itemSectionRenderer.contents.length > 0;
          walk(item);
          if (hadSectionContents && item.itemSectionRenderer.contents.length === 0) {
            node.splice(i, 1);
          }
        }
        return;
      }
      for (const key in node) {
        if (!Object.prototype.hasOwnProperty.call(node, key)) continue;
        if (key === 'adPlacements' || key === 'playerAds' || key === 'adSlots' || key === 'adBreakHeartbeatParams') {
          const val = node[key];
          stripped += Array.isArray(val) ? Math.max(1, val.length) : 1;
          delete node[key];
        } else if (typeof node[key] === 'object' && node[key] !== null) {
          walk(node[key]);
        }
      }
    }

    try { walk(obj); } catch (_) {}
    if (stripped > 0) notifyAdBlocked(stripped);
    return stripped;
  }

  if (CFG.adBlock) {
    let _initPlayer = undefined;
    try {
      Object.defineProperty(window, 'ytInitialPlayerResponse', {
        configurable: true,
        get: () => _initPlayer,
        set: (val) => {
          captureVideoDetails(val);
          stripAdsFromJson(val);
          _initPlayer = val;
        }
      });
    } catch (_) {}

    const origFetch = window.fetch;
    if (typeof origFetch === 'function') {
      window.fetch = async function(input, init) {
        const url = typeof input === 'string' ? input : (input && input.url ? input.url : '');
        const resp = await origFetch.apply(this, arguments);
        if (
          url.includes('/youtubei/v1/player') ||
          url.includes('/youtubei/v1/next') ||
          url.includes('/youtubei/v1/get_watch') ||
          url.includes('/youtubei/v1/browse') ||
          url.includes('/youtubei/v1/search')
        ) {
          try {
            const data = await resp.clone().json();
            captureVideoDetails(data);
            const stripped = stripAdsFromJson(data);
            if (stripped === 0) return resp;

            // Build clean headers without stale content-encoding / content-length
            const cleanHeaders = new Headers();
            resp.headers.forEach((v, k) => {
              const lk = k.toLowerCase();
              if (lk !== 'content-encoding' && lk !== 'content-length') {
                cleanHeaders.set(k, v);
              }
            });
            cleanHeaders.set('content-type', 'application/json; charset=UTF-8');

            const modified = new Response(JSON.stringify(data), {
              status: resp.status,
              statusText: resp.statusText,
              headers: cleanHeaders
            });
            try {
              Object.defineProperty(modified, 'url', { value: resp.url, configurable: true });
            } catch (_) {}
            return modified;
          } catch (_) {
            return resp;
          }
        }
        return resp;
      };
    }

    const origParse = JSON.parse;
    JSON.parse = function(text, reviver) {
      const parsed = origParse.call(this, text, reviver);
      if (parsed && typeof parsed === 'object') {
        if ('videoDetails' in parsed || 'playerResponse' in parsed) {
          captureVideoDetails(parsed);
        }
        if ('adPlacements' in parsed || 'playerAds' in parsed || 'adSlots' in parsed) {
          stripAdsFromJson(parsed);
        }
      }
      return parsed;
    };
  }

  // =========================================================================
  // 5. PURE-CSS LAYOUT POLISH (100% Preserves Video Title, Channel & Comments!)
  // =========================================================================
  function buildCssText() {
    let css = `
      html, body, ytm-app {
        background-color: #000000 !important;
      }
      ytm-promoted-sparkles-web-renderer,
      ytm-promoted-video-renderer,
      ytm-companion-ad-renderer,
      ytm-ad-image-companion-renderer,
      ytm-ad-slot-renderer,
      ytm-in-feed-ad-layout-renderer,
      ad-slot-renderer,
      .ad-showing .video-ads,
      .ytp-ad-module,
      .ytp-ad-overlay-container,
      .ytp-ad-player-overlay,
      ytm-mealbar-promo-renderer,
      ytm-statement-banner-renderer,
      .ytm-autonav-bar-promo,
      .open-in-app-button,
      ytm-app-promo-banner-renderer,
      .ytp-unmute,
      .ytp-unmute-inner,
      button.ytp-unmute,
      .ytm-unmute-button {
        display: none !important;
        height: 0 !important;
        visibility: hidden !important;
        pointer-events: none !important;
      }

      /* Hide redundant All / Related filter chip bar on watch screen ONLY
         (Strictly excludes Comments sort chips inside engagement panels!) */
      html.vibe-on-watch ytm-related-chip-cloud-renderer,
      html.vibe-on-watch .related-chips-slot-wrapper,
      html.vibe-on-watch ytm-single-column-watch-next-results-renderer > ytm-feed-filter-chip-bar-renderer,
      html.vibe-on-watch .related-items-container ytm-chip-cloud-renderer {
        display: none !important;
        height: 0 !important;
        margin: 0 !important;
        padding: 0 !important;
      }

      /* Strictly guarantee native Title, Channel, Subscribe, and Comments stay visible */
      html.vibe-on-watch:not(.vibe-pip-mode) ytm-slim-video-metadata-section-renderer {
        display: flex !important;
        visibility: visible !important;
        opacity: 1 !important;
      }
      html.vibe-on-watch:not(.vibe-pip-mode) ytm-comments-entry-point-header-renderer,
      html.vibe-on-watch:not(.vibe-pip-mode) video-metadata-carousel-view-model {
        visibility: visible !important;
        opacity: 1 !important;
      }

      /* Classic YouTube Red Progress Bar */
      .ytp-play-progress,
      .progress-bar-played,
      .ytProgressBarLineProgressBarPlayed,
      .ytp-scrubber-button,
      .progress-bar-playhead-dot,
      .ytProgressBarPlayheadProgressBarPlayheadDot {
        background-color: #ff0033 !important;
      }

      /* Subtle collapse chevron at top-left on watch screen -> minimizes video to bottom-right box */
      #vibe-watch-collapse {
        position: fixed;
        top: 56px;
        left: 8px;
        width: 32px;
        height: 32px;
        border-radius: 50%;
        background: rgba(0, 0, 0, 0.34);
        border: none;
        color: #ffffff;
        display: none;
        align-items: center;
        justify-content: center;
        z-index: 999990;
        cursor: pointer;
        padding: 0;
      }
      html.vibe-on-watch:not(.vibe-pip-mode):not(.vibe-mini-mode) #vibe-watch-collapse {
        display: flex;
      }

      /* Safety-net fallback metadata card (ONLY shown if YouTube SPA ever fails to render native title) */
      #vibe-meta-fallback {
        padding: 12px 14px 10px 14px;
        background: #000000;
        color: #f4f4f5;
        font-family: Roboto, sans-serif;
        border-bottom: 1px solid #18181b;
      }
      #vibe-meta-fallback .vmf-title {
        font-size: 17px;
        font-weight: 700;
        line-height: 1.3;
        color: #ffffff;
        margin: 0 0 6px 0;
      }
      #vibe-meta-fallback .vmf-row {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 10px;
      }
      #vibe-meta-fallback .vmf-sub {
        font-size: 12.5px;
        color: #a1a1aa;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
      #vibe-meta-fallback .vmf-reload {
        background: #27272a;
        color: #f4f4f5;
        border: none;
        border-radius: 999px;
        padding: 6px 12px;
        font-size: 12px;
        font-weight: 600;
        flex-shrink: 0;
      }

      /* Gesture feedback overlays */
      #vibe-seek-overlay {
        position: fixed;
        top: 0;
        left: 0;
        pointer-events: none;
        z-index: 999998;
        display: none;
        align-items: center;
        justify-content: center;
        background: rgba(255, 255, 255, 0.16);
        color: #ffffff;
        font-family: Roboto, sans-serif;
        font-size: 15px;
        font-weight: 700;
        text-shadow: 0 1px 4px rgba(0, 0, 0, 0.8);
      }
      #vibe-speed-badge {
        position: fixed;
        top: 62px;
        left: 50%;
        transform: translateX(-50%);
        pointer-events: none;
        z-index: 999999;
        display: none;
        background: rgba(0, 0, 0, 0.8);
        color: #ffffff;
        padding: 5px 12px;
        border-radius: 999px;
        font-family: Roboto, sans-serif;
        font-size: 12px;
        font-weight: 700;
      }

      /* In-app Miniplayer mode: hide YouTube's touch controls overlay only (zero <video> reflow!) */
      html.vibe-mini-mode .player-controls-content,
      html.vibe-mini-mode #player-control-overlay,
      html.vibe-mini-mode .ytm-player-controls-top,
      html.vibe-mini-mode .ytm-player-controls-bottom,
      html.vibe-mini-mode #vibe-watch-collapse {
        display: none !important;
        visibility: hidden !important;
      }

      /* Full-bleed clean video for Android System PiP mode */
      html.vibe-pip-mode, html.vibe-pip-mode body {
        overflow: hidden !important;
        background: #000000 !important;
      }
      html.vibe-pip-mode ytm-mobile-topbar-renderer,
      html.vibe-pip-mode ytm-pivot-bar-renderer,
      html.vibe-pip-mode ytm-watch-metadata,
      html.vibe-pip-mode ytm-slim-video-metadata-section-renderer,
      html.vibe-pip-mode ytm-item-section-renderer,
      html.vibe-pip-mode .watch-below-the-player,
      html.vibe-pip-mode .player-controls-content,
      html.vibe-pip-mode #player-control-overlay {
        display: none !important;
        visibility: hidden !important;
      }
      html.vibe-pip-mode video {
        position: fixed !important;
        top: 0 !important;
        left: 0 !important;
        width: 100vw !important;
        height: 100vh !important;
        max-width: 100vw !important;
        max-height: 100vh !important;
        object-fit: contain !important;
        background: #000000 !important;
        z-index: 2147483647 !important;
      }
    `;

    if (CFG.smoothT606) {
      css += `
      * {
        backdrop-filter: none !important;
        -webkit-backdrop-filter: none !important;
      }
      #cinematics,
      .ytm-cinematics,
      ytm-cinematic-container-renderer,
      canvas.ytm-cinematics-canvas {
        display: none !important;
      }
      `;
    }

    if (CFG.hideShorts) {
      css += `
      ytm-reel-shelf-renderer,
      ytm-rich-section-renderer:has(ytm-reel-shelf-renderer),
      ytm-pivot-bar-item-renderer:has(.pivot-shorts) {
        display: none !important;
      }
      `;
    }
    return css;
  }

  function injectStyles() {
    try {
      const parent = document.head || document.documentElement;
      if (!parent) return false;
      let style = document.getElementById('vibetube-style');
      if (!style) {
        style = document.createElement('style');
        style.id = 'vibetube-style';
        style.textContent = buildCssText();
        parent.appendChild(style);
      } else if (document.head && style.parentNode !== document.head) {
        document.head.appendChild(style);
      }
      return true;
    } catch (_) {
      return false;
    }
  }

  // Immediately inject as soon as document.documentElement exists (before first paint!)
  if (!injectStyles()) {
    try {
      const rootObs = new MutationObserver(() => {
        if (document.documentElement) {
          if (isWatchRoute()) setHtmlClass('vibe-on-watch', true);
          if (injectStyles()) rootObs.disconnect();
        }
      });
      rootObs.observe(document, { childList: true, subtree: true });
    } catch (_) {}
  }

  // =========================================================================
  // 6. EVENT-DRIVEN ROUTE SYNC + GUARANTEED VISIBLE WATCH TITLE & COMMENTS
  // =========================================================================
  let lastRouteKey = '';
  let lastWatchVid = '';
  let watchEnteredAt = 0;
  let userScrolledWatch = false;

  function getVideoId() {
    try {
      const u = new URL(window.location.href);
      if (u.pathname === '/watch') return u.searchParams.get('v') || '';
      if (u.pathname.startsWith('/shorts/')) return u.pathname.split('/')[2] || '';
    } catch (_) {}
    return '';
  }

  function resetWatchScrollToTop() {
    if (userScrolledWatch || !isWatchRoute()) return;
    try {
      if (window.scrollY > 0) window.scrollTo(0, 0);
      if (document.documentElement && document.documentElement.scrollTop > 0) {
        document.documentElement.scrollTop = 0;
      }
      if (document.body && document.body.scrollTop > 0) {
        document.body.scrollTop = 0;
      }
      const app = document.querySelector('ytm-app');
      if (app && app.scrollTop > 0) app.scrollTop = 0;
    } catch (_) {}
  }

  function removeFallbackMeta() {
    const fb = document.getElementById('vibe-meta-fallback');
    if (fb && fb.parentNode) fb.parentNode.removeChild(fb);
  }

  function renderFallbackMeta(below, vid) {
    try {
      const cached = (vid && videoMetaCache[vid]) || null;
      const rawTitle = (cached && cached.title) || document.title.replace(/\s*-\s*YouTube\s*$/i, '').trim();
      if (!rawTitle || rawTitle === 'YouTube' || rawTitle === 'VibeTube') return;

      let fb = document.getElementById('vibe-meta-fallback');
      if (fb && fb.getAttribute('data-vid') === vid) return;
      removeFallbackMeta();

      fb = document.createElement('div');
      fb.id = 'vibe-meta-fallback';
      fb.setAttribute('data-vid', vid || '');

      const h = document.createElement('div');
      h.className = 'vmf-title';
      h.textContent = rawTitle;
      fb.appendChild(h);

      const row = document.createElement('div');
      row.className = 'vmf-row';

      const sub = document.createElement('div');
      sub.className = 'vmf-sub';
      const parts = [];
      if (cached && cached.author) parts.push(cached.author);
      if (cached && cached.viewCount) {
        const n = Number(cached.viewCount);
        if (isFinite(n) && n > 0) parts.push(n.toLocaleString() + ' lượt xem');
      }
      sub.textContent = parts.join(' · ') || 'YouTube';
      row.appendChild(sub);

      const btn = document.createElement('button');
      btn.className = 'vmf-reload';
      btn.type = 'button';
      btn.textContent = 'Hiện bình luận';
      btn.addEventListener('click', (e) => {
        e.stopPropagation();
        window.location.reload();
      });
      row.appendChild(btn);

      fb.appendChild(row);
      below.insertBefore(fb, below.firstChild);
    } catch (_) {}
  }

  function ensureWatchMetaVisible(allowFallback) {
    try {
      if (!isWatchRoute()) {
        removeFallbackMeta();
        return;
      }
      if (!document.documentElement) return;
      if (document.documentElement.classList.contains('vibe-mini-mode') ||
          document.documentElement.classList.contains('vibe-pip-mode')) return;

      const player = document.querySelector('#player-container-id, .player-container');
      const below = document.querySelector('.watch-below-the-player, ytm-single-column-watch-next-results-renderer');
      const meta = document.querySelector('ytm-slim-video-metadata-section-renderer, ytm-watch-metadata');

      if (!userScrolledWatch && (Date.now() - watchEnteredAt) < 2000) {
        resetWatchScrollToTop();
      }

      if (meta && meta.getBoundingClientRect().height > 12) {
        removeFallbackMeta();
        if (player && below && window.scrollY < 4) {
          const pr = player.getBoundingClientRect();
          const mr = meta.getBoundingClientRect();
          // If native title ever slips behind fixed player (e.g. collapsed placeholder), fix exact spacer!
          if (pr.height > 80 && mr.top < pr.bottom - 4) {
            const placeholder = document.querySelector('ytm-watch .player-placeholder, ytm-watch .player-size');
            if (placeholder && placeholder.getBoundingClientRect().height < pr.height - 4) {
              placeholder.style.setProperty('min-height', Math.ceil(pr.height) + 'px', 'important');
            } else {
              const curMt = parseFloat(window.getComputedStyle(below).marginTop) || 0;
              const fixPx = Math.ceil(pr.bottom - mr.top);
              below.style.setProperty('margin-top', (curMt + fixPx) + 'px', 'important');
            }
          }
        }
        return;
      }

      // If native title still absent after 1.8s on /watch, show safety-net fallback cleanly
      if (allowFallback && below && (Date.now() - watchEnteredAt) >= 1800) {
        if (player && window.scrollY < 4) {
          const pr = player.getBoundingClientRect();
          const br = below.getBoundingClientRect();
          if (pr.height > 80 && br.top < pr.bottom - 4) {
            const placeholder = document.querySelector('ytm-watch .player-placeholder, ytm-watch .player-size');
            if (placeholder && placeholder.getBoundingClientRect().height < pr.height - 4) {
              placeholder.style.setProperty('min-height', Math.ceil(pr.height) + 'px', 'important');
            }
          }
        }
        renderFallbackMeta(below, getVideoId());
      }
    } catch (_) {}
  }

  function syncRouteState() {
    const path = window.location.pathname || '/';
    const vid = getVideoId();
    const onWatch = !CFG.isBehindBrowse && path.startsWith('/watch');
    setHtmlClass('vibe-on-watch', onWatch);
    injectStyles();

    const routeKey = path + '|' + vid;
    if (routeKey !== lastRouteKey) {
      const wasWatch = lastRouteKey.startsWith('/watch');
      lastRouteKey = routeKey;

      if (onWatch && vid !== lastWatchVid) {
        lastWatchVid = vid;
        watchEnteredAt = Date.now();
        userScrolledWatch = false;
        removeFallbackMeta();
        resetWatchScrollToTop();
        setTimeout(() => ensureWatchMetaVisible(false), 320);
        setTimeout(() => ensureWatchMetaVisible(false), 900);
        setTimeout(() => ensureWatchMetaVisible(true), 2000);
      } else if (!onWatch) {
        lastWatchVid = '';
        removeFallbackMeta();
      }

      if (!CFG.isBehindBrowse) {
        try {
          if (window.VibeBridge && window.VibeBridge.onRouteChanged) {
            window.VibeBridge.onRouteChanged(onWatch, !wasWatch && onWatch);
          }
        } catch (_) {}
      }
      setTimeout(injectHeaderIcons, 250);
    }
  }

  try {
    const origPush = history.pushState.bind(history);
    history.pushState = function() {
      const res = origPush.apply(this, arguments);
      syncRouteState();
      return res;
    };
    const origReplace = history.replaceState.bind(history);
    history.replaceState = function() {
      const res = origReplace.apply(this, arguments);
      syncRouteState();
      return res;
    };
    window.addEventListener('popstate', syncRouteState, { passive: true });
    window.addEventListener('yt-navigate-start', syncRouteState, { passive: true });
    window.addEventListener('yt-navigate-finish', () => {
      syncRouteState();
      if (isWatchRoute()) ensureWatchMetaVisible(false);
    }, { passive: true });
  } catch (_) {}

  // =========================================================================
  // 7. HEADER CONTROLS (100% TrustedHTML-Safe DOM SVGs!)
  // =========================================================================
  function injectHeaderIcons() {
    try {
      const path = window.location.pathname || '/';
      const isSubPage = path !== '/' && !path.startsWith('/watch') && !path.startsWith('/shorts');

      const topbar = document.querySelector('ytm-mobile-topbar-renderer header, header.mobile-topbar-header, ytm-mobile-topbar-renderer');
      if (topbar) {
        let backBtn = document.getElementById('vibe-channel-back-btn');
        if (isSubPage) {
          if (!backBtn) {
            backBtn = document.createElement('button');
            backBtn.id = 'vibe-channel-back-btn';
            backBtn.type = 'button';
            backBtn.title = 'Quay lại';
            backBtn.style.cssText = 'background:transparent;border:none;padding:8px 10px;display:inline-flex;align-items:center;justify-content:center;color:#f4f4f5;cursor:pointer;flex-shrink:0;';
            backBtn.appendChild(makeSvgIcon(['M19 12H5', 'm12 19-7-7 7-7'], 21, 2.1));
            backBtn.addEventListener('click', (e) => {
              e.stopPropagation();
              history.back();
            });
            topbar.insertBefore(backBtn, topbar.firstChild);
          }
          backBtn.style.display = 'inline-flex';
        } else if (backBtn) {
          backBtn.style.display = 'none';
        }
      }

      if (!document.getElementById('vibe-topbar-settings')) {
        const headerRight = document.querySelector(
          'ytm-mobile-topbar-renderer .mobile-topbar-header-content, ytm-mobile-topbar-renderer .topbar-menu-button-avatar-button'
        );
        if (headerRight && headerRight.parentElement) {
          const btn = document.createElement('button');
          btn.id = 'vibe-topbar-settings';
          btn.type = 'button';
          btn.title = 'Cài đặt VibeTube';
          btn.style.cssText = 'background:transparent;border:none;padding:6px 8px;display:inline-flex;align-items:center;justify-content:center;color:#e4e4e7;cursor:pointer;';
          btn.appendChild(makeSvgIcon(['M12 2L4 5v6c0 5.2 3.4 10 8 11 4.6-1 8-5.8 8-11V5l-8-3z'], 19, 1.8));
          btn.addEventListener('click', (e) => {
            e.stopPropagation();
            try { if (window.VibeBridge && window.VibeBridge.openSettings) window.VibeBridge.openSettings(); } catch (_) {}
          });
          headerRight.parentElement.insertBefore(btn, headerRight);
        }
      }

      if (!CFG.isBehindBrowse && document.body && !document.getElementById('vibe-watch-collapse')) {
        const wb = document.createElement('button');
        wb.id = 'vibe-watch-collapse';
        wb.type = 'button';
        wb.title = 'Thu nhỏ video';
        wb.appendChild(makeSvgIcon(['m6 9 6 6 6-6'], 20, 2.2));
        wb.addEventListener('click', (e) => {
          e.stopPropagation();
          e.preventDefault();
          try {
            if (window.VibeBridge && window.VibeBridge.minimizeVideo) window.VibeBridge.minimizeVideo();
          } catch (_) {}
        });
        document.body.appendChild(wb);
      }
    } catch (_) {}
  }

  // =========================================================================
  // 8. VIDEO GESTURES: DOUBLE-TAP ±10s & HOLD 2x (Swipe-down is native Kotlin 90fps!)
  // =========================================================================
  let lastTapTime = 0, lastTapSide = '', accumSeek = 0, seekHideTimer = null;
  let longPressTimer = null, isBoosting2x = false, savedRate = 1.0;
  let touchStartX = 0, touchStartY = 0;

  function ensureOverlays() {
    if (!document.body) return;
    if (!document.getElementById('vibe-seek-overlay')) {
      const ov = document.createElement('div');
      ov.id = 'vibe-seek-overlay';
      document.body.appendChild(ov);
    }
    if (!document.getElementById('vibe-speed-badge')) {
      const sb = document.createElement('div');
      sb.id = 'vibe-speed-badge';
      sb.textContent = '2x ▶▶';
      document.body.appendChild(sb);
    }
  }

  function showSeekFeedback(video, side, seconds) {
    ensureOverlays();
    const ov = document.getElementById('vibe-seek-overlay');
    if (!ov) return;
    const rect = video.getBoundingClientRect();
    ov.style.top = rect.top + 'px';
    ov.style.height = rect.height + 'px';
    ov.style.width = (rect.width * 0.42) + 'px';
    if (side === 'right') {
      ov.style.left = (rect.left + rect.width * 0.58) + 'px';
      ov.style.borderRadius = '50% 0 0 50%';
      ov.textContent = '+' + Math.abs(seconds) + ' giây ▶▶';
    } else {
      ov.style.left = rect.left + 'px';
      ov.style.borderRadius = '0 50% 50% 0';
      ov.textContent = '◀◀ -' + Math.abs(seconds) + ' giây';
    }
    ov.style.display = 'flex';
    clearTimeout(seekHideTimer);
    seekHideTimer = setTimeout(() => { ov.style.display = 'none'; accumSeek = 0; }, 650);
  }

  function bindGestures() {
    if (CFG.isBehindBrowse || window.__VIBE_GESTURES_V36__) return;
    window.__VIBE_GESTURES_V36__ = true;

    document.addEventListener('touchstart', function(e) {
      if (!isWatchRoute() || e.touches.length !== 1) return;
      if (document.documentElement &&
          (document.documentElement.classList.contains('vibe-pip-mode') ||
           document.documentElement.classList.contains('vibe-mini-mode'))) return;

      const video = document.querySelector('video');
      if (!video) return;
      const rect = video.getBoundingClientRect();
      const t = e.touches[0];

      // Mark user-initiated interaction below the video so we never fight their scroll
      if (t.clientY > rect.bottom) {
        userScrolledWatch = true;
        return;
      }

      if (t.clientX < rect.left || t.clientX > rect.right ||
          t.clientY < rect.top || t.clientY > (rect.bottom - 24)) return;
      if (e.target && e.target.closest && e.target.closest('#vibe-watch-collapse, button, a, input, [role="slider"]')) return;

      touchStartX = t.clientX; touchStartY = t.clientY;

      clearTimeout(longPressTimer);
      longPressTimer = setTimeout(() => {
        if (!video.paused) {
          savedRate = video.playbackRate || 1.0;
          video.playbackRate = 2.0;
          isBoosting2x = true;
          ensureOverlays();
          const sb = document.getElementById('vibe-speed-badge');
          if (sb) sb.style.display = 'block';
        }
      }, 450);

      const relX = (t.clientX - rect.left) / rect.width;
      const side = relX >= 0.62 ? 'right' : (relX <= 0.38 ? 'left' : 'center');
      const now = Date.now();
      if (side !== 'center' && side === lastTapSide && (now - lastTapTime) < 330) {
        clearTimeout(longPressTimer);
        const delta = side === 'right' ? 10 : -10;
        if (isFinite(video.duration)) {
          video.currentTime = Math.max(0, Math.min(video.duration, video.currentTime + delta));
          accumSeek += delta;
          showSeekFeedback(video, side, accumSeek);
        }
        lastTapTime = now;
      } else {
        lastTapTime = now;
        lastTapSide = side;
      }
    }, { passive: true });

    document.addEventListener('touchmove', function(e) {
      if (e.touches.length !== 1) return;
      const t = e.touches[0];
      if (Math.abs(t.clientX - touchStartX) > 12 || Math.abs(t.clientY - touchStartY) > 12) {
        clearTimeout(longPressTimer);
      }
    }, { passive: true });

    function endTouch() {
      clearTimeout(longPressTimer);
      if (isBoosting2x) {
        isBoosting2x = false;
        const v = document.querySelector('video');
        if (v) v.playbackRate = savedRate;
        const sb = document.getElementById('vibe-speed-badge');
        if (sb) sb.style.display = 'none';
      }
    }
    document.addEventListener('touchend', endTouch, { passive: true });
    document.addEventListener('touchcancel', endTouch, { passive: true });
  }

  // =========================================================================
  // 9. LIGHTWEIGHT 800ms HEARTBEAT (Zero crashes, zero layout thrash!)
  // =========================================================================
  let lastVideoId = '', unmutedId = '', sponsorSegments = [], lastStateKey = '', readySentId = '';

  function fetchSponsor(vid) {
    if (!CFG.sponsorBlock || !vid) return;
    sponsorSegments = [];
    const cats = encodeURIComponent(JSON.stringify(['sponsor', 'selfpromo', 'interaction']));
    fetch('https://sponsor.ajay.app/api/skipSegments?videoID=' + encodeURIComponent(vid) + '&categories=' + cats)
      .then(r => r.ok ? r.json() : [])
      .then(list => {
        if (Array.isArray(list)) {
          sponsorSegments = list.map(s => s.segment).filter(seg => Array.isArray(seg) && seg.length === 2);
        }
      })
      .catch(() => {});
  }

  function lightweightTick() {
    try {
      syncRouteState();
      injectHeaderIcons();
      if (CFG.isBehindBrowse) return;

      const video = document.querySelector('video');
      const vid = getVideoId();

      if (vid && vid !== lastVideoId) {
        lastVideoId = vid;
        fetchSponsor(vid);
      }

      if (isWatchRoute()) {
        ensureWatchMetaVisible(true);
      }

      if (video) {
        const adShowing = CFG.adBlock && !!document.querySelector('.ad-showing, .ad-interrupting');
        if (adShowing) {
          video.muted = true;
          if (isFinite(video.duration) && video.duration > 0) video.currentTime = video.duration - 0.1;
          const skip = document.querySelector('.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern');
          if (skip) { skip.click(); notifyAdBlocked(1); }
        } else if (video.muted && vid && unmutedId !== vid) {
          const unmuteBtn = document.querySelector('.ytp-unmute, button.ytp-unmute');
          if (unmuteBtn) try { unmuteBtn.click(); } catch (_) {}
          video.muted = false;
          if (video.volume === 0) video.volume = 1.0;
          unmutedId = vid;
        }

        if (CFG.sponsorBlock && sponsorSegments.length > 0 && !video.paused) {
          const t = video.currentTime;
          for (const seg of sponsorSegments) {
            if (t >= seg[0] && t < seg[1] - 0.5) { video.currentTime = seg[1]; break; }
          }
        }

        if (isFinite(video.duration) && video.duration > 0) {
          const permille = Math.round((video.currentTime / video.duration) * 1000);
          try { if (window.VibeBridge && window.VibeBridge.onProgressUpdate) window.VibeBridge.onProgressUpdate(permille); } catch (_) {}
        }

        if (video.readyState >= 2 && vid && readySentId !== vid) {
          readySentId = vid;
          ensureWatchMetaVisible(false);
          try { if (window.VibeBridge && window.VibeBridge.onVideoReady) window.VibeBridge.onVideoReady(); } catch (_) {}
        }

        const isPlaying = !video.paused && !video.ended && video.readyState >= 2;
        const title = document.title.replace(/\s*-\s*YouTube\s*$/i, '').trim() || 'VibeTube';
        const stateKey = vid + '|' + isPlaying + '|' + title;
        if (stateKey !== lastStateKey) {
          lastStateKey = stateKey;
          try {
            if (window.VibeBridge && window.VibeBridge.onVideoStateChanged) {
              window.VibeBridge.onVideoStateChanged(vid, title, 'YouTube', isPlaying, true);
            }
          } catch (_) {}
        }
      } else if (lastStateKey !== 'NONE') {
        lastStateKey = 'NONE';
        try {
          if (window.VibeBridge && window.VibeBridge.onVideoStateChanged) {
            window.VibeBridge.onVideoStateChanged('', 'VibeTube', '', false, false);
          }
        } catch (_) {}
      }
    } catch (_) {}
  }

  window.__VIBE_CONTROLS__ = {
    togglePlay: () => { const v = document.querySelector('video'); if (!v) return; if (v.paused) v.play().catch(() => {}); else v.pause(); },
    play: () => { const v = document.querySelector('video'); if (v) v.play().catch(() => {}); },
    pause: () => { const v = document.querySelector('video'); if (v) v.pause(); },
    seekBy: (s) => { const v = document.querySelector('video'); if (v && isFinite(v.duration)) v.currentTime = Math.max(0, Math.min(v.duration, v.currentTime + s)); },
    setMiniMode: (on) => {
      setHtmlClass('vibe-mini-mode', !!on);
      if (on) {
        const v = document.querySelector('video');
        if (v && !v.ended && v.paused) {
          v.play().catch(() => {});
        }
      }
    },
    setPipMode: (on) => {
      setHtmlClass('vibe-pip-mode', !!on);
      if (on) { const v = document.querySelector('video'); if (v && v.paused) v.play().catch(() => {}); }
    }
  };

  function onDomReady() {
    injectStyles();
    syncRouteState();
    injectHeaderIcons();
    bindGestures();
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', onDomReady, { once: true });
  } else {
    onDomReady();
  }

  setInterval(lightweightTick, 800);
})();
        """.trimIndent()
    }
}
