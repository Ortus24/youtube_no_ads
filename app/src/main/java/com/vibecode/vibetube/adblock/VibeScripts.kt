package com.vibecode.vibetube.adblock

import com.vibecode.vibetube.data.AppPreferences

/**
 * VibeTube v3.7 — Pure Native Watch UI + Surgical Player-Only Ad Stripper.
 *
 * Key architectural fix in v3.7:
 * - NEVER mutates ytInitialData, watchNextResponse, /youtubei/v1/next, /browse, or /search JSON!
 *   (Mutating logged-in watchNextResponse/ytInitialData with Vietnam watch adSlots broke YouTube's
 *    watch-next hydration and dropped slimVideoMetadataSectionRenderer + Comments!)
 * - Pre-roll & mid-roll VIDEO ads are stripped surgically ONLY from playerResponse objects
 *   (identified by streamingData / playabilityStatus), plus runtime ad-skipper & network AdBlocker.
 * - Feed & Watch banner ads (ShopeePay, Shopee, promoted cards) are hidden 100% cleanly via CSS.
 * - Zero fake fallback boxes: YouTube's authentic native Title, @channel, Subscribe, Like/Dislike,
 *   Share, Description sheet, and Comments card render identically to the official YouTube app!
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
  if (window.__VIBE_V37_INIT__) return;
  window.__VIBE_V37_INIT__ = true;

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

    try {
      const origBehindPush = history.pushState.bind(history);
      history.pushState = function(state, title, url) {
        if (typeof url === 'string' && isWatchUrl(url)) {
          try {
            const full = new URL(url, window.location.origin).href;
            if (window.VibeBridge && window.VibeBridge.openVideoFromBehind) {
              window.VibeBridge.openVideoFromBehind(full);
              return;
            }
          } catch (_) {}
        }
        return origBehindPush.apply(this, arguments);
      };
    } catch (_) {}
  }

  // =========================================================================
  // 4. SURGICAL PLAYER-ONLY AD STRIPPER
  //    ONLY removes pre-roll/mid-roll ad keys on playerResponse objects.
  //    NEVER mutates watchNextResponse or ytInitialData -> Title, Channel,
  //    Subscribe, Like/Dislike & Comments are 100% untouched native YouTube!
  // =========================================================================
  const PLAYER_AD_KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams'];

  function stripPlayerResponseOnly(pr) {
    if (!pr || typeof pr !== 'object' || Array.isArray(pr)) return 0;
    // Strictly verify this is a playerResponse (NOT watchNextResponse / ytInitialData!)
    if (!('streamingData' in pr) && !('playabilityStatus' in pr) && !('videoDetails' in pr)) {
      return 0;
    }
    let stripped = 0;
    for (let i = 0; i < PLAYER_AD_KEYS.length; i++) {
      const k = PLAYER_AD_KEYS[i];
      if (k in pr) {
        const val = pr[k];
        stripped += Array.isArray(val) ? Math.max(1, val.length) : 1;
        delete pr[k];
      }
    }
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
          stripPlayerResponseOnly(val);
          _initPlayer = val;
        }
      });
    } catch (_) {}

    const origFetch = window.fetch;
    if (typeof origFetch === 'function') {
      window.fetch = async function(input, init) {
        const url = typeof input === 'string' ? input : (input && input.url ? input.url : '');
        const resp = await origFetch.apply(this, arguments);
        // ONLY intercept /youtubei/v1/player and /youtubei/v1/get_watch (playerResponse part only!)
        if (url.includes('/youtubei/v1/player') || url.includes('/youtubei/v1/get_watch')) {
          try {
            const data = await resp.clone().json();
            let stripped = 0;
            if (Array.isArray(data)) {
              for (let i = 0; i < data.length; i++) {
                if (data[i] && data[i].playerResponse) {
                  stripped += stripPlayerResponseOnly(data[i].playerResponse);
                }
              }
            } else {
              stripped += stripPlayerResponseOnly(data);
              if (data && data.playerResponse) {
                stripped += stripPlayerResponseOnly(data.playerResponse);
              }
            }
            if (stripped === 0) return resp;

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
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
        // ONLY strip if parsed is a playerResponse (NEVER ytInitialData / watchNextResponse!)
        if ('streamingData' in parsed || 'playabilityStatus' in parsed) {
          stripPlayerResponseOnly(parsed);
        }
      }
      return parsed;
    };
  }

  // =========================================================================
  // 5. PURE-CSS AD HIDING & WATCH LAYOUT POLISH
  // =========================================================================
  function buildCssText() {
    let css = `
      html, body, ytm-app {
        background-color: #000000 !important;
      }
      /* Hide all display/feed/watch banner ads (ShopeePay, Shopee, promoted cards) purely in CSS */
      ytm-promoted-sparkles-web-renderer,
      ytm-promoted-video-renderer,
      ytm-companion-ad-renderer,
      ytm-ad-image-companion-renderer,
      ytm-ad-slot-renderer,
      ytm-in-feed-ad-layout-renderer,
      ad-slot-renderer,
      ytm-item-section-renderer:has(> ytm-ad-slot-renderer:only-child),
      ytm-item-section-renderer:has(> ad-slot-renderer:only-child),
      ytm-item-section-renderer:has(> ytm-promoted-sparkles-web-renderer:only-child),
      ytm-item-section-renderer:has(> ytm-in-feed-ad-layout-renderer:only-child),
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
        min-height: 0 !important;
        margin: 0 !important;
        padding: 0 !important;
        visibility: hidden !important;
        pointer-events: none !important;
      }

      /* Hide ONLY the redundant All / Related chip bar itself — NEVER hide .related-chips-slot-wrapper
         because on logged-in YouTube mobile, .related-chips-slot-wrapper wraps Title + Channel + Comments! */
      html.vibe-on-watch ytm-related-chip-cloud-renderer {
        display: none !important;
        height: 0 !important;
        margin: 0 !important;
        padding: 0 !important;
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

      /* Android System PiP mode: DO NOT resize or position:fixed <video>!
         Android natively locks WebView at full width and GPU-scales the exact 16:9 video frame
         to fill the entire PiP window edge-to-edge. We only hide overlays/sheets cleanly. */
      html.vibe-pip-mode .player-controls-content,
      html.vibe-pip-mode #player-control-overlay,
      html.vibe-pip-mode .ytm-player-controls-top,
      html.vibe-pip-mode .ytm-player-controls-bottom,
      html.vibe-pip-mode #vibe-watch-collapse,
      html.vibe-pip-mode panel-container,
      html.vibe-pip-mode bottom-sheet-container,
      html.vibe-pip-mode snackbar-container,
      html.vibe-pip-mode .ytp-spinner,
      html.vibe-pip-mode .ytp-bezel {
        display: none !important;
        visibility: hidden !important;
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

  // Inject styles the instant document.documentElement exists (before first paint!)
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
  // 6. EVENT-DRIVEN ROUTE SYNC + SCROLL-TO-TOP + ZERO-OVERLAP GUARD
  // =========================================================================
  let lastRouteKey = '';
  let lastWatchVid = '';
  let watchEnteredAt = 0;
  let userScrolledWatch = false;
  let lastDiagSent = '';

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

  function reportWatchDiagIfNeeded() {
    try {
      if (!isWatchRoute() || !window.VibeBridge || !window.VibeBridge.onWatchDiag) return;
      const wn = document.querySelector('ytm-single-column-watch-next-results-renderer');
      const kids = wn ? Array.prototype.slice.call(wn.children, 0, 6).map(c =>
        c.tagName.toLowerCase().replace(/^ytm-/, '') + ':' + Math.round(c.getBoundingClientRect().height)
      ).join(',') : 'no-wn';
      const meta = document.querySelector('ytm-slim-video-metadata-section-renderer');
      const mInfo = meta ? ('m=' + Math.round(meta.getBoundingClientRect().top) + '/' + Math.round(meta.getBoundingClientRect().height)) : 'm=null';
      const msg = mInfo + ' sy=' + Math.round(window.scrollY) + ' [' + kids + ']';
      if (msg !== lastDiagSent) {
        lastDiagSent = msg;
        window.VibeBridge.onWatchDiag(msg);
      }
    } catch (_) {}
  }

  function ensureWatchLayoutClean() {
    try {
      if (!isWatchRoute() || !document.documentElement) return;
      if (document.documentElement.classList.contains('vibe-mini-mode') ||
          document.documentElement.classList.contains('vibe-pip-mode')) return;

      if (!userScrolledWatch && (Date.now() - watchEnteredAt) < 1800) {
        resetWatchScrollToTop();
      }

      const player = document.querySelector('#player-container-id, .player-container');
      const meta = document.querySelector('ytm-slim-video-metadata-section-renderer, ytm-watch-metadata');
      const below = document.querySelector('.watch-below-the-player, ytm-single-column-watch-next-results-renderer');
      if (player && meta && below && window.scrollY < 4) {
        const pr = player.getBoundingClientRect();
        const mr = meta.getBoundingClientRect();
        if (pr.height > 80 && mr.height > 10 && mr.top < pr.bottom - 4) {
          const placeholder = document.querySelector('ytm-watch .player-placeholder, ytm-watch .player-size');
          if (placeholder && placeholder.getBoundingClientRect().height < pr.height - 4) {
            placeholder.style.setProperty('min-height', Math.ceil(pr.height) + 'px', 'important');
          }
        }
      }
      reportWatchDiagIfNeeded();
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
        resetWatchScrollToTop();
        setTimeout(ensureWatchLayoutClean, 350);
        setTimeout(ensureWatchLayoutClean, 1100);
        setTimeout(ensureWatchLayoutClean, 2200);
      } else if (!onWatch) {
        lastWatchVid = '';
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
      if (isWatchRoute()) ensureWatchLayoutClean();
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
    if (CFG.isBehindBrowse || window.__VIBE_GESTURES_V37__) return;
    window.__VIBE_GESTURES_V37__ = true;

    document.addEventListener('touchstart', function(e) {
      if (!isWatchRoute() || e.touches.length !== 1) return;
      if (document.documentElement &&
          (document.documentElement.classList.contains('vibe-pip-mode') ||
           document.documentElement.classList.contains('vibe-mini-mode'))) return;

      const video = document.querySelector('video');
      if (!video) return;
      const rect = video.getBoundingClientRect();
      const t = e.touches[0];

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
  let userPaused = false;
  let pipResumeUntil = 0;
  let lastPlayingAt = 0;
  let hookedVideoEl = null;

  function getChannelName() {
    try {
      const ch = document.querySelector(
        'ytm-slim-video-metadata-section-renderer .slim-owner-channel-name, ' +
        'ytm-slim-video-metadata-section-renderer .ytm-channel-name, ' +
        'ytm-slim-video-metadata-section-renderer a[href^="/@"], ' +
        'ytm-slim-video-metadata-section-renderer a[href^="/channel/"]'
      );
      if (ch && ch.textContent) {
        const t = ch.textContent.trim();
        if (t) return t;
      }
    } catch (_) {}
    return 'YouTube';
  }

  function bindVideoPauseGuard(video) {
    if (!video || hookedVideoEl === video) return;
    hookedVideoEl = video;
    video.addEventListener('play', () => {
      userPaused = false;
      lastPlayingAt = Date.now();
    }, { passive: true });
    video.addEventListener('pause', () => {
      // If Android PiP / Home transition fires an involuntary pause while user didn't pause, resume immediately!
      if (!userPaused && Date.now() < pipResumeUntil && !video.ended) {
        setTimeout(() => {
          if (!userPaused && video.paused && !video.ended) {
            video.play().catch(() => {});
          }
        }, 120);
      }
    }, { passive: true });
  }

  function syncWebMediaSessionHandlers() {
    try {
      if (!('mediaSession' in navigator) || !navigator.mediaSession) return;
      const ms = navigator.mediaSession;
      const safeSet = (act, fn) => { try { ms.setActionHandler(act, fn); } catch (_) {} };
      safeSet('play', () => window.__VIBE_CONTROLS__.play());
      safeSet('pause', () => window.__VIBE_CONTROLS__.pause());
      safeSet('seekbackward', () => window.__VIBE_CONTROLS__.seekBy(-10));
      safeSet('seekforward', () => window.__VIBE_CONTROLS__.seekBy(10));
      safeSet('previoustrack', () => window.__VIBE_CONTROLS__.seekBy(-10));
      safeSet('nexttrack', () => window.__VIBE_CONTROLS__.seekBy(10));
      safeSet('seekto', (d) => {
        if (d && typeof d.seekTime === 'number') window.__VIBE_CONTROLS__.seekTo(d.seekTime);
      });
    } catch (_) {}
  }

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
        ensureWatchLayoutClean();
      }

      if (video) {
        bindVideoPauseGuard(video);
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

        const posMs = isFinite(video.currentTime) ? Math.max(0, Math.round(video.currentTime * 1000)) : 0;
        const durMs = (isFinite(video.duration) && video.duration > 0) ? Math.round(video.duration * 1000) : 0;
        if (durMs > 0) {
          const permille = Math.round((posMs / durMs) * 1000);
          try {
            if (window.VibeBridge && window.VibeBridge.onProgressUpdate) {
              window.VibeBridge.onProgressUpdate(permille, posMs, durMs);
            }
          } catch (_) {}
        }

        if (video.readyState >= 2 && vid && readySentId !== vid) {
          readySentId = vid;
          ensureWatchLayoutClean();
          syncWebMediaSessionHandlers();
          try { if (window.VibeBridge && window.VibeBridge.onVideoReady) window.VibeBridge.onVideoReady(); } catch (_) {}
        }

        const isPlaying = !video.paused && !video.ended && video.readyState >= 2;
        if (isPlaying) lastPlayingAt = Date.now();
        const title = document.title.replace(/\s*-\s*YouTube\s*$/i, '').trim() || 'VibeTube';
        const channel = getChannelName();
        const stateKey = vid + '|' + isPlaying + '|' + title + '|' + channel + '|' + (durMs > 0 ? Math.round(durMs / 1000) : 0);
        if (stateKey !== lastStateKey) {
          lastStateKey = stateKey;
          syncWebMediaSessionHandlers();
          try {
            if (window.VibeBridge && window.VibeBridge.onVideoStateChanged) {
              window.VibeBridge.onVideoStateChanged(vid, title, channel, isPlaying, true, posMs, durMs);
            }
          } catch (_) {}
        }
      } else if (lastStateKey !== 'NONE') {
        lastStateKey = 'NONE';
        try {
          if (window.VibeBridge && window.VibeBridge.onVideoStateChanged) {
            window.VibeBridge.onVideoStateChanged('', 'VibeTube', '', false, false, 0, 0);
          }
        } catch (_) {}
      }
    } catch (_) {}
  }

  window.__VIBE_CONTROLS__ = {
    togglePlay: () => {
      const v = document.querySelector('video');
      if (!v) return;
      if (v.paused) {
        userPaused = false;
        v.play().catch(() => {});
      } else {
        userPaused = true;
        pipResumeUntil = 0;
        v.pause();
      }
      setTimeout(lightweightTick, 120);
    },
    play: () => {
      userPaused = false;
      const v = document.querySelector('video');
      if (v) v.play().catch(() => {});
      setTimeout(lightweightTick, 120);
    },
    pause: () => {
      userPaused = true;
      pipResumeUntil = 0;
      const v = document.querySelector('video');
      if (v) v.pause();
      setTimeout(lightweightTick, 120);
    },
    seekBy: (s) => {
      const v = document.querySelector('video');
      if (v && isFinite(v.duration)) {
        v.currentTime = Math.max(0, Math.min(v.duration, v.currentTime + s));
        setTimeout(lightweightTick, 120);
      }
    },
    seekTo: (sec) => {
      const v = document.querySelector('video');
      if (v && isFinite(v.duration) && isFinite(sec)) {
        v.currentTime = Math.max(0, Math.min(v.duration, sec));
        setTimeout(lightweightTick, 120);
      }
    },
    setMiniMode: (on) => {
      setHtmlClass('vibe-mini-mode', !!on);
      if (on) {
        const v = document.querySelector('video');
        if (v && !v.ended && v.paused && !userPaused) {
          v.play().catch(() => {});
        }
      }
    },
    setPipMode: (on) => {
      setHtmlClass('vibe-pip-mode', !!on);
      if (on) {
        const v = document.querySelector('video');
        const wasPlaying = v && (!v.paused || (Date.now() - lastPlayingAt) < 2000);
        if (wasPlaying && !userPaused) {
          pipResumeUntil = Date.now() + 2600;
          const keepAlive = () => {
            const cur = document.querySelector('video');
            if (cur && cur.paused && !cur.ended && !userPaused) {
              cur.play().catch(() => {});
            }
          };
          keepAlive();
          setTimeout(keepAlive, 160);
          setTimeout(keepAlive, 450);
          setTimeout(keepAlive, 950);
          setTimeout(keepAlive, 1600);
        }
        syncWebMediaSessionHandlers();
      } else {
        pipResumeUntil = 0;
      }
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
