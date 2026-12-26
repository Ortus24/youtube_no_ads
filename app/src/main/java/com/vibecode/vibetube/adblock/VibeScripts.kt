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

    fun buildDocumentStartScript(
        prefs: AppPreferences,
        isBehindBrowse: Boolean = false,
        maxSmoothHeight: Int = 720
    ): String {
        val adBlock = prefs.adBlockEnabled
        val smoothMode = prefs.t606SmoothMode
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
    smoothT606: $smoothMode,
    maxSmoothHeight: $maxSmoothHeight,
    bgPlay: $bgPlay,
    sponsorBlock: $sponsorBlock,
    hideShorts: $hideShorts,
    isBehindBrowse: $isBehindBrowse
  };

  function isWatchRoute() {
    return !CFG.isBehindBrowse && (window.location.pathname || '').startsWith('/watch');
  }

  function isShortsRoute() {
    const p = window.location.pathname || '/';
    return !CFG.isBehindBrowse && (p === '/shorts' || p.startsWith('/shorts/'));
  }

  function isChannelPath(path) {
    const p = (path || '/').replace(/\/+$/, '') || '/';
    return (
      p.startsWith('/@') ||
      p.startsWith('/channel/') ||
      p.startsWith('/c/') ||
      p.startsWith('/user/')
    );
  }

  function isChannelRoute() {
    return isChannelPath(window.location.pathname || '/');
  }

  function setHtmlClass(cls, on) {
    if (document.documentElement) {
      document.documentElement.classList.toggle(cls, !!on);
    }
  }

  if (isWatchRoute()) {
    setHtmlClass('vibe-on-watch', true);
  }
  if (isShortsRoute()) {
    setHtmlClass('vibe-on-shorts', true);
  }
  if (isChannelRoute()) {
    setHtmlClass('vibe-on-channel', true);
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
  // 1. HARDWARE DECODER & BATTERY OPTIMIZER (Block software AV1, match screen)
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
            if (config && config.video && (config.video.height > CFG.maxSmoothHeight || config.video.framerate > 45)) {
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
  // 3. BEHIND-BROWSE MODE: INTERCEPT /watch & /shorts TAPS, BLOCK INLINE PREVIEW
  // =========================================================================
  if (CFG.isBehindBrowse) {
    try {
      HTMLMediaElement.prototype.play = function() {
        try { this.pause(); } catch (_) {}
        return Promise.resolve();
      };
    } catch (_) {}

    function isPlayableMediaUrl(raw) {
      if (!raw || typeof raw !== 'string') return false;
      try {
        const u = new URL(raw, window.location.origin);
        if (u.pathname === '/watch' && u.searchParams.has('v')) return true;
        if (u.pathname === '/shorts' || u.pathname.startsWith('/shorts/')) return true;
        return false;
      } catch (_) {
        return raw.includes('/watch?v=') || raw.includes('/shorts');
      }
    }

    function openMediaInMain(raw) {
      try {
        const full = new URL(raw, window.location.origin).href;
        if (window.VibeBridge && window.VibeBridge.openVideoFromBehind) {
          window.VibeBridge.openVideoFromBehind(full);
          return true;
        }
      } catch (_) {}
      return false;
    }

    document.addEventListener('click', function(e) {
      const target = e.target;
      if (!target || !target.closest) return;

      // 1) Explicit video or Shorts card links (<a href="/watch?v=..."> or <a href="/shorts/...">)
      const a = target.closest('a[href]');
      if (a) {
        const href = a.getAttribute('href') || a.href;
        if (isPlayableMediaUrl(href) && openMediaInMain(href)) {
          e.preventDefault();
          e.stopPropagation();
          e.stopImmediatePropagation();
          return;
        }
      }

      // 1b) Shorts lockup cards whose inner click target sits outside <a>
      const shortsCard = target.closest('ytm-shorts-lockup-view-model, ytm-reel-item-renderer');
      if (shortsCard) {
        const innerA = shortsCard.querySelector('a[href*="/shorts"]');
        const sHref = innerA ? (innerA.getAttribute('href') || innerA.href) : 'https://m.youtube.com/shorts';
        if (openMediaInMain(sHref)) {
          e.preventDefault();
          e.stopPropagation();
          e.stopImmediatePropagation();
          return;
        }
      }

      // 2) Bottom pivot bar "Shorts" tab (SPA click without <a> href) -> open in main WebView!
      const pivot = target.closest('ytm-pivot-bar-item-renderer');
      if (pivot) {
        const isShortsPivot = !!pivot.querySelector('.pivot-shorts') ||
          (pivot.textContent || '').trim().toLowerCase() === 'shorts';
        if (isShortsPivot && openMediaInMain('https://m.youtube.com/shorts')) {
          e.preventDefault();
          e.stopPropagation();
          e.stopImmediatePropagation();
        }
      }
    }, true);

    try {
      const origBehindPush = history.pushState.bind(history);
      history.pushState = function(state, title, url) {
        if (typeof url === 'string' && isPlayableMediaUrl(url) && openMediaInMain(url)) {
          return;
        }
        return origBehindPush.apply(this, arguments);
      };
      const origBehindReplace = history.replaceState.bind(history);
      history.replaceState = function(state, title, url) {
        if (typeof url === 'string' && isPlayableMediaUrl(url) && openMediaInMain(url)) {
          return;
        }
        return origBehindReplace.apply(this, arguments);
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
  const videoChannelCache = Object.create(null);

  function cacheChannelFromPlayer(pr) {
    try {
      const vd = pr && pr.videoDetails;
      if (vd && vd.videoId) {
        videoChannelCache[vd.videoId] = {
          channelId: String(vd.channelId || ''),
          author: String(vd.author || ''),
          isLive: !!vd.isLive,
          isLiveContent: !!vd.isLiveContent
        };
      }
    } catch (_) {}
  }

  function stripPlayerResponseOnly(pr) {
    if (!pr || typeof pr !== 'object' || Array.isArray(pr)) return 0;
    // Strictly verify this is a playerResponse (NOT watchNextResponse / ytInitialData!)
    if (!('streamingData' in pr) && !('playabilityStatus' in pr) && !('videoDetails' in pr)) {
      return 0;
    }
    cacheChannelFromPlayer(pr);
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

  function isReelAdEntry(entry) {
    if (!entry || typeof entry !== 'object') return false;
    if ('adSlotRenderer' in entry || 'adPlacement' in entry || 'reelAdEntry' in entry) return true;
    const cmd = entry.command || {};
    const rwe = cmd.reelWatchEndpoint || {};
    if ('adClientParams' in rwe || 'adSignalsInfo' in rwe ||
        rwe.inputType === 'REEL_WATCH_INPUT_TYPE_SEEDLESS_AD') {
      return true;
    }
    try {
      const s = JSON.stringify(entry);
      if (s.includes('"adSlotRenderer"') ||
          s.includes('"adClientParams"') ||
          s.includes('"adBadgeRenderer"') ||
          s.includes('"adBadgeViewModel"') ||
          s.includes('"sponsoredBadge"') ||
          s.includes('"REEL_WATCH_INPUT_TYPE_SEEDLESS_AD"') ||
          s.includes('googleadservices.com') ||
          s.includes('doubleclick.net')) {
        return true;
      }
    } catch (_) {}
    return false;
  }

  function buildJsonResponse(origResp, data) {
    const cleanHeaders = new Headers();
    origResp.headers.forEach((v, k) => {
      const lk = k.toLowerCase();
      if (lk !== 'content-encoding' && lk !== 'content-length') {
        cleanHeaders.set(k, v);
      }
    });
    cleanHeaders.set('content-type', 'application/json; charset=UTF-8');
    const modified = new Response(JSON.stringify(data), {
      status: origResp.status,
      statusText: origResp.statusText,
      headers: cleanHeaders
    });
    try {
      Object.defineProperty(modified, 'url', { value: origResp.url, configurable: true });
    } catch (_) {}
    return modified;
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
        const isSpaDataReq =
          url.includes('/youtubei/v1/browse') ||
          url.includes('/youtubei/v1/search') ||
          url.includes('/youtubei/v1/next') ||
          url.includes('/youtubei/v1/reel/');
        if (isSpaDataReq) {
          try { if (window.__VIBE_SPA_START__) window.__VIBE_SPA_START__(); } catch (_) {}
        }
        let resp;
        try {
          resp = await origFetch.apply(this, arguments);
        } catch (err) {
          if (isSpaDataReq) {
            try { if (window.__VIBE_SPA_DONE__) window.__VIBE_SPA_DONE__(100); } catch (_) {}
          }
          throw err;
        }
        if (isSpaDataReq) {
          try { if (window.__VIBE_SPA_DONE__) window.__VIBE_SPA_DONE__(150); } catch (_) {}
        }

        // 1) Strip Sponsored/Ad entries from Shorts reel_watch_sequence BEFORE they enter the carousel!
        if (url.includes('/youtubei/v1/reel/reel_watch_sequence')) {
          try {
            const data = await resp.clone().json();
            if (data && Array.isArray(data.entries)) {
              const before = data.entries.length;
              data.entries = data.entries.filter(e => !isReelAdEntry(e));
              const removed = before - data.entries.length;
              if (removed > 0) {
                notifyAdBlocked(removed);
                return buildJsonResponse(resp, data);
              }
            }
          } catch (_) {}
          return resp;
        }

        // 2) Strip pre-roll/mid-roll video ads on player / get_watch / reel_item_watch playerResponse
        if (url.includes('/youtubei/v1/player') ||
            url.includes('/youtubei/v1/get_watch') ||
            url.includes('/youtubei/v1/reel/reel_item_watch')) {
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
            return buildJsonResponse(resp, data);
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
      if (typeof text === 'string' && text.length > 500 &&
          (text.includes('adPlacements') || text.includes('playerAds') || text.includes('adSlots'))) {
        if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
          // ONLY strip if parsed is a playerResponse (NEVER ytInitialData / watchNextResponse!)
          if ('streamingData' in parsed || 'playabilityStatus' in parsed) {
            stripPlayerResponseOnly(parsed);
          }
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
      ytm-ad-badge-renderer,
      ad-badge-view-model,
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

      /* Prevent flash of sponsored Shorts reels while runtime auto-skip advances to the next Short */
      ytm-reel-video-renderer:has(ad-slot-renderer, ytm-ad-slot-renderer, ad-badge-view-model, ytm-ad-badge-renderer, ytm-promoted-sparkles-web-renderer) {
        opacity: 0 !important;
      }

      /* Hide ONLY the redundant All / Related chip bar itself — NEVER hide .related-chips-slot-wrapper
         because on logged-in YouTube mobile, .related-chips-slot-wrapper wraps Title + Channel + Comments! */
      html.vibe-on-watch ytm-related-chip-cloud-renderer {
        display: none !important;
        height: 0 !important;
        margin: 0 !important;
        padding: 0 !important;
      }

      /* Hide disabled "Comments are turned off. Learn more" cards so users never mis-tap into Google Help/Terms */
      html.vibe-on-watch ytm-item-section-renderer:has(yt-comments-entry-point-message-view-model a[href*="support.google.com"]),
      html.vibe-on-watch ytm-item-section-renderer:has(ytm-comments-entry-point-header-renderer a[href*="support.google.com"]),
      html.vibe-on-watch ytm-item-section-renderer:has(a[href*="support.google.com/youtube/answer/9706180"]),
      html.vibe-on-watch yt-video-metadata-carousel-view-model:has(yt-comments-entry-point-message-view-model a[href*="support.google.com"]),
      html.vibe-on-watch yt-comments-entry-point-message-view-model:has(a[href*="support.google.com"]),
      html.vibe-on-watch ytm-comments-entry-point-header-renderer:has(a[href*="support.google.com"]) {
        display: none !important;
        height: 0 !important;
        min-height: 0 !important;
        margin: 0 !important;
        padding: 0 !important;
      }

      /* Instant tactile press feedback & smooth SPA Skeleton Shimmer (Zero lag on T606!) */
      yt-tab-shape,
      [role="tab"],
      ytm-pivot-bar-item-renderer,
      yt-chip-cloud-chip-renderer,
      ytm-chip-cloud-chip-renderer {
        transition: opacity 75ms ease !important;
      }
      yt-tab-shape:active,
      [role="tab"]:active,
      ytm-pivot-bar-item-renderer:active,
      yt-chip-cloud-chip-renderer:active,
      ytm-chip-cloud-chip-renderer:active {
        opacity: 0.65 !important;
      }

      @keyframes vibe-bar-slide {
        0% { transform: translateX(-65%); }
        100% { transform: translateX(165%); }
      }
      @keyframes vibe-skel-pulse {
        0%, 100% { opacity: 0.92; }
        50% { opacity: 0.42; }
      }

      #vibe-spa-bar {
        position: fixed;
        top: 0;
        left: 0;
        width: 100%;
        height: 2.5px;
        z-index: 999997;
        overflow: hidden;
        pointer-events: none;
        opacity: 0;
        transition: opacity 150ms ease;
        background: rgba(255, 0, 51, 0.16);
      }
      #vibe-spa-bar.active {
        opacity: 1;
      }
      #vibe-spa-bar-fill {
        width: 45%;
        height: 100%;
        background: #ff0033;
        border-radius: 2px;
        will-change: transform;
        animation: vibe-bar-slide 900ms cubic-bezier(0.4, 0, 0.2, 1) infinite;
      }

      #vibe-tab-skeleton {
        position: fixed;
        left: 0;
        right: 0;
        top: 100px;
        bottom: 50px;
        z-index: 999980;
        background: #000000;
        pointer-events: none;
        opacity: 0;
        visibility: hidden;
        transition: opacity 150ms ease;
        overflow: hidden;
        padding: 12px 14px;
        box-sizing: border-box;
      }
      #vibe-tab-skeleton.show {
        opacity: 1;
        visibility: visible;
      }
      #vibe-tab-skeleton .vsk-wrap {
        animation: vibe-skel-pulse 1.05s ease-in-out infinite;
        will-change: opacity;
      }
      #vibe-tab-skeleton .vsk-blk {
        background: #1c1c20;
        border-radius: 8px;
      }
      #vibe-tab-skeleton .vsk-pill {
        background: #222227;
        border-radius: 999px;
      }
      #vibe-tab-skeleton .vsk-row {
        display: flex;
        gap: 12px;
        margin-bottom: 14px;
      }
      #vibe-tab-skeleton .vsk-thumb-sm {
        width: 152px;
        height: 86px;
        flex-shrink: 0;
      }
      #vibe-tab-skeleton .vsk-col {
        flex: 1;
        display: flex;
        flex-direction: column;
        gap: 8px;
        padding-top: 2px;
      }
      #vibe-tab-skeleton .vsk-grid {
        display: grid;
        grid-template-columns: 1fr 1fr;
        gap: 8px;
      }
      #vibe-tab-skeleton .vsk-short {
        aspect-ratio: 9 / 15;
        width: 100%;
        border-radius: 10px;
      }
      #vibe-tab-skeleton .vsk-feed-card {
        margin-bottom: 18px;
      }
      #vibe-tab-skeleton .vsk-thumb-lg {
        width: 100%;
        aspect-ratio: 16 / 9;
        border-radius: 10px;
        margin-bottom: 10px;
      }
      #vibe-tab-skeleton .vsk-feed-meta {
        display: flex;
        gap: 10px;
        align-items: flex-start;
      }
      #vibe-tab-skeleton .vsk-avatar {
        width: 36px;
        height: 36px;
        flex-shrink: 0;
      }

      /* Channel detail pages: remove the entire YouTube/title/search header row (keep 48px flow spacer),
         and render our dedicated fixed #vibe-channel-topbar on document.body with ONLY the back button! */
      html.vibe-on-channel ytm-mobile-topbar-renderer:not([data-mode="searching"]) {
        display: block !important;
        height: 48px !important;
        min-height: 48px !important;
        max-height: 48px !important;
        background: #000000 !important;
        overflow: hidden !important;
        transform: none !important;
      }
      html.vibe-on-channel ytm-mobile-topbar-renderer:not([data-mode="searching"]) > * {
        display: none !important;
        height: 0 !important;
        min-height: 0 !important;
        overflow: hidden !important;
      }
      #vibe-channel-topbar {
        position: fixed !important;
        top: 0 !important;
        left: 0 !important;
        right: 0 !important;
        height: 48px !important;
        background: #000000 !important;
        z-index: 999995 !important;
        display: none !important;
        align-items: center !important;
        padding: 0 4px !important;
        box-sizing: border-box !important;
        pointer-events: auto !important;
      }
      html.vibe-on-channel:not(.vibe-pip-mode):not(.vibe-mini-mode) #vibe-channel-topbar {
        display: flex !important;
      }
      html.vibe-on-channel:has(ytm-mobile-topbar-renderer[data-mode="searching"]) #vibe-channel-topbar,
      html.vibe-on-channel:has(header.mobile-topbar-header[data-mode="searching"]) #vibe-channel-topbar {
        display: none !important;
      }

      /* =====================================================================
         OFFICIAL YOUTUBE-STYLE SEARCH UI (AMOLED #000, pill input, white text,
         history clock / search icons, clean diagonal insert arrow, zero blue!)
         ===================================================================== */
      ytm-mobile-topbar-renderer header[data-mode="searching"],
      ytm-mobile-topbar-renderer[data-mode="searching"] header {
        background: #000000 !important;
        box-shadow: none !important;
        border-bottom: none !important;
        padding-right: 8px !important;
      }
      ytm-mobile-topbar-renderer header[data-mode="searching"] #vibe-topbar-settings,
      ytm-mobile-topbar-renderer[data-mode="searching"] #vibe-topbar-settings {
        display: none !important;
      }
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentInputWrapper {
        background: transparent !important;
      }
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentInputContainer {
        align-items: center !important;
        gap: 8px !important;
      }
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentInputBox,
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentInputBoxDark,
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentInputBoxDark.ytSearchboxComponentInputBoxHasFocus {
        background-color: #212121 !important;
        border: none !important;
        border-radius: 999px !important;
        box-shadow: none !important;
        height: 36px !important;
        min-height: 36px !important;
        padding: 0 8px 0 14px !important;
        margin: 0 !important;
      }
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentInput {
        color: #f1f1f1 !important;
        font-size: 15.5px !important;
        font-weight: 400 !important;
        caret-color: #f1f1f1 !important;
        background: transparent !important;
      }
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentInput::placeholder {
        color: #9e9e9e !important;
      }
      /* Hide clunky inline search button inside pill (matches official app — Enter/Search on keyboard submits!) */
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentSearchButton,
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentSearchButtonDark {
        display: none !important;
        width: 0 !important;
        min-width: 0 !important;
        padding: 0 !important;
        margin: 0 !important;
        border: none !important;
      }
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentVoiceSearchWrapper {
        margin-left: 0 !important;
      }
      yt-searchbox.ytSearchboxComponentMweb .ytSearchboxComponentVoiceSearchWrapper button {
        background-color: #212121 !important;
        border-radius: 50% !important;
        width: 36px !important;
        height: 36px !important;
        min-width: 36px !important;
        padding: 0 !important;
        color: #f1f1f1 !important;
      }
      .ytSearchboxComponentSuggestionsContainer,
      .ytSearchboxComponentSuggestionsContainerDark {
        background-color: #000000 !important;
        border: none !important;
        box-shadow: none !important;
        padding: 6px 0 12px 0 !important;
      }
      .ytSuggestionComponentSuggestion,
      .ytSuggestionComponentSuggestion.ytSuggestionComponentMweb {
        background-color: #000000 !important;
        border-bottom: none !important;
        min-height: 50px !important;
        padding: 3px 6px 3px 16px !important;
        display: flex !important;
        align-items: center !important;
        color: #f1f1f1 !important;
        font-size: 15.5px !important;
        -webkit-tap-highlight-color: rgba(255, 255, 255, 0.08) !important;
      }
      .ytSuggestionComponentSuggestion:active,
      .ytSuggestionComponentSuggestionHover:hover {
        background-color: rgba(255, 255, 255, 0.07) !important;
      }
      .ytSuggestionComponentMweb.ytSuggestionComponentPersonalizedSuggestion,
      .ytSuggestionComponentPersonalizedSuggestion {
        color: #f1f1f1 !important;
      }
      .ytSuggestionComponentMweb .ytSuggestionComponentText,
      .ytSuggestionComponentText {
        color: #f1f1f1 !important;
        font-size: 15.5px !important;
        font-weight: 500 !important;
        line-height: 1.32 !important;
        padding: 6px 8px 6px 0 !important;
        flex: 1 1 auto !important;
        min-width: 0 !important;
        display: flex !important;
        align-items: center !important;
      }
      .ytSuggestionComponentBold {
        color: #ffffff !important;
        font-weight: 700 !important;
      }
      .ytSuggestionComponentIcon {
        display: none !important;
      }
      .vibe-sugg-icon {
        width: 24px !important;
        height: 24px !important;
        margin-right: 18px !important;
        display: inline-flex !important;
        align-items: center !important;
        justify-content: center !important;
        color: #e4e4e7 !important;
        flex-shrink: 0 !important;
        pointer-events: none !important;
      }
      .ytSuggestionComponentRightContainer {
        display: flex !important;
        align-items: center !important;
        gap: 4px !important;
        flex-shrink: 0 !important;
        margin-left: 4px !important;
      }
      .ytSuggestionComponentVisualSuggestThumbnail,
      .ytSuggestionComponentEntitySuggestThumbnail {
        border-radius: 6px !important;
        object-fit: cover !important;
      }
      .ytSuggestionComponentQueryBuilderButton,
      .vibe-sugg-fill {
        background: transparent !important;
        border: none !important;
        color: #e4e4e7 !important;
        width: 42px !important;
        height: 42px !important;
        padding: 0 !important;
        display: inline-flex !important;
        align-items: center !important;
        justify-content: center !important;
        cursor: pointer !important;
        flex-shrink: 0 !important;
      }
      /* Hide ugly blue "Remove" text on every history row; reveal clean monochrome pill on long-press! */
      .ytSuggestionComponentRemoveLink,
      .ytSuggestionComponentRemoveLinkDark {
        display: none !important;
        color: #f4f4f5 !important;
        background: #27272a !important;
        border-radius: 999px !important;
        padding: 5px 12px !important;
        margin-right: 6px !important;
        font-size: 12px !important;
        font-weight: 600 !important;
        text-decoration: none !important;
      }
      .ytSuggestionComponentSuggestion.vibe-show-remove .ytSuggestionComponentRemoveLink,
      .ytSuggestionComponentSuggestion.vibe-show-remove .ytSuggestionComponentRemoveLinkDark {
        display: inline-flex !important;
      }
      .ytSuggestionComponentSuggestion.vibe-show-remove .vibe-sugg-fill,
      .ytSuggestionComponentSuggestion.vibe-show-remove .ytSuggestionComponentQueryBuilderButton {
        display: none !important;
      }
      #vibe-channel-back-btn {
        background: transparent !important;
        border: none !important;
        width: 48px !important;
        height: 48px !important;
        padding: 0 !important;
        margin: 0 !important;
        display: inline-flex !important;
        align-items: center !important;
        justify-content: center !important;
        color: #f4f4f5 !important;
        cursor: pointer !important;
        pointer-events: auto !important;
        touch-action: manipulation !important;
        -webkit-tap-highlight-color: rgba(255, 255, 255, 0.16) !important;
      }
      #vibe-channel-back-btn:active {
        opacity: 0.55 !important;
      }

      /* Keep expanded Comments / Description engagement panels & fullscreen settings dialogs below status bar
         (offsets our -48dp watch header shift so drag handle, title & X button stay 100% visible!) */
      html.vibe-on-watch ytm-engagement-panel-section-list-renderer.is-fullscreen .engagement-panel-container,
      html.vibe-on-watch .dialog-container.dialog-fullscreen,
      html.vibe-on-watch .ytSpecDialogLayoutFullscreen {
        padding-top: 48px !important;
        box-sizing: border-box !important;
        background-color: #0f0f0f !important;
      }
      html.vibe-on-watch.vibe-panel-fullscreen #vibe-watch-collapse,
      html.vibe-on-watch:has(ytm-engagement-panel-section-list-renderer.is-fullscreen) #vibe-watch-collapse,
      html.vibe-on-watch.vibe-panel-fullscreen #vibe-watch-timer,
      html.vibe-on-watch:has(ytm-engagement-panel-section-list-renderer.is-fullscreen) #vibe-watch-timer,
      html.vibe-on-watch.vibe-web-overlay-open #vibe-watch-collapse,
      html.vibe-on-watch.vibe-web-overlay-open #vibe-watch-timer {
        display: none !important;
      }

      /* Native-look Live Chat entry card injected on active livestreams (since m.youtube.com omits Live Chat!) */
      #vibe-livechat-card {
        display: flex;
        flex-direction: column;
        gap: 6px;
        margin: 8px 12px 12px;
        padding: 12px 14px;
        background: #18181b;
        border-radius: 12px;
        color: #f4f4f5;
        font-family: Roboto, sans-serif;
        cursor: pointer;
        -webkit-tap-highlight-color: rgba(255, 255, 255, 0.08);
      }
      #vibe-livechat-card:active {
        background: #232329;
      }
      #vibe-livechat-card .vlc-top {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 8px;
      }
      #vibe-livechat-card .vlc-left {
        display: flex;
        align-items: center;
        gap: 8px;
      }
      #vibe-livechat-card .vlc-dot {
        width: 8px;
        height: 8px;
        border-radius: 50%;
        background: #ff0033;
        flex-shrink: 0;
      }
      #vibe-livechat-card .vlc-title {
        font-size: 14px;
        font-weight: 700;
        color: #ffffff;
      }
      #vibe-livechat-card .vlc-pill {
        font-size: 11px;
        font-weight: 600;
        color: #e4e4e7;
        background: #27272a;
        padding: 3px 9px;
        border-radius: 999px;
      }
      #vibe-livechat-card .vlc-sub {
        font-size: 12px;
        color: #a1a1aa;
        line-height: 1.35;
      }

      /* Fix Shorts 125%+ horizontal zoom/crop on tall 20:9 phones: fit full video width cleanly inside screen! */
      html.vibe-on-shorts .html5-video-container {
        width: 100% !important;
        height: 100% !important;
        background: #000000 !important;
      }
      html.vibe-on-shorts video.video-stream,
      html.vibe-on-shorts .html5-video-container video {
        width: 100% !important;
        height: 100% !important;
        left: 0 !important;
        top: 0 !important;
        right: 0 !important;
        bottom: 0 !important;
        object-fit: contain !important;
        object-position: center center !important;
      }
      html.vibe-on-shorts .ytm-reel-player-poster,
      html.vibe-on-shorts .shorts-video-poster,
      html.vibe-on-shorts .ytp-cued-thumbnail-overlay-image {
        object-fit: contain !important;
        background-size: contain !important;
        background-color: #000000 !important;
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

      /* Subtle Sleep Timer pill next to collapse chevron on watch screen */
      #vibe-watch-timer {
        position: fixed;
        top: 56px;
        left: 46px;
        min-width: 32px;
        height: 32px;
        border-radius: 999px;
        background: rgba(0, 0, 0, 0.34);
        border: none;
        color: #ffffff;
        display: none;
        align-items: center;
        justify-content: center;
        gap: 5px;
        z-index: 999990;
        cursor: pointer;
        padding: 0 7px;
        box-sizing: border-box;
        font-family: Roboto, sans-serif;
        font-size: 11px;
        font-weight: 700;
      }
      #vibe-watch-timer.active {
        background: rgba(0, 0, 0, 0.62);
        padding: 0 10px;
      }
      #vibe-watch-timer .vwt-dot {
        width: 6px;
        height: 6px;
        border-radius: 50%;
        background: #ff0033;
        display: none;
        flex-shrink: 0;
      }
      #vibe-watch-timer.active .vwt-dot {
        display: inline-block;
      }
      #vibe-watch-timer .vwt-lbl {
        display: none;
      }
      #vibe-watch-timer.active .vwt-lbl {
        display: inline;
      }
      html.vibe-on-watch:not(.vibe-pip-mode):not(.vibe-mini-mode) #vibe-watch-timer {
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
      html.vibe-mini-mode #vibe-watch-collapse,
      html.vibe-mini-mode #vibe-watch-timer {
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
      html.vibe-pip-mode #vibe-watch-timer,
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
          if (isShortsRoute()) setHtmlClass('vibe-on-shorts', true);
          if (isChannelRoute()) setHtmlClass('vibe-on-channel', true);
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
      if (u.pathname.endsWith('/live')) {
        const ipr = window.ytInitialPlayerResponse;
        if (ipr && ipr.videoDetails && ipr.videoDetails.videoId) return ipr.videoDetails.videoId;
      }
    } catch (_) {}
    return '';
  }

  function isCurrentVideoLive() {
    const vid = getVideoId();
    if (!vid) return false;
    if (videoChannelCache[vid] && videoChannelCache[vid].isLive) return true;
    try {
      const ipr = window.ytInitialPlayerResponse;
      if (ipr && ipr.videoDetails && ipr.videoDetails.videoId === vid && ipr.videoDetails.isLive) {
        return true;
      }
    } catch (_) {}
    try {
      const badge = document.querySelector('.ytp-live-badge, .ytp-live');
      if (badge && badge.offsetParent !== null && getComputedStyle(badge).display !== 'none') {
        return true;
      }
      const meta = document.querySelector('ytm-slim-video-metadata-section-renderer');
      if (meta) {
        const txt = (meta.innerText || '').toLowerCase();
        if (txt.includes('watching now') || txt.includes('đang xem') || txt.includes('người đang xem')) {
          return true;
        }
      }
    } catch (_) {}
    return false;
  }

  let lastPrefetchedLiveVid = '';

  function ensureLiveChatCard() {
    try {
      if (CFG.isBehindBrowse) return;
      const existing = document.getElementById('vibe-livechat-card');
      const vid = getVideoId();
      if (!isWatchRoute() || !vid || !isCurrentVideoLive()) {
        if (existing) existing.remove();
        return;
      }
      if (vid !== lastPrefetchedLiveVid) {
        lastPrefetchedLiveVid = vid;
        try {
          if (window.VibeBridge && window.VibeBridge.onLiveStreamDetected) {
            window.VibeBridge.onLiveStreamDetected(vid);
          }
        } catch (_) {}
      }
      const meta = document.querySelector('ytm-slim-video-metadata-section-renderer');
      if (!meta || !meta.parentNode) return;

      if (existing) {
        existing.setAttribute('data-vid', vid);
        if (existing.previousElementSibling !== meta) {
          meta.parentNode.insertBefore(existing, meta.nextSibling);
        }
        return;
      }

      // 100% TrustedHTML-safe DOM creation (zero innerHTML!)
      const card = document.createElement('div');
      card.id = 'vibe-livechat-card';
      card.setAttribute('role', 'button');
      card.setAttribute('data-vid', vid);

      const topRow = document.createElement('div');
      topRow.className = 'vlc-top';

      const left = document.createElement('div');
      left.className = 'vlc-left';

      const dot = document.createElement('span');
      dot.className = 'vlc-dot';
      const title = document.createElement('span');
      title.className = 'vlc-title';
      title.textContent = 'Trò chuyện trực tiếp';
      left.appendChild(dot);
      left.appendChild(title);

      const pill = document.createElement('span');
      pill.className = 'vlc-pill';
      pill.textContent = 'Mở chat';

      topRow.appendChild(left);
      topRow.appendChild(pill);

      const sub = document.createElement('div');
      sub.className = 'vlc-sub';
      sub.textContent = 'Nhấn để xem và gửi bình luận trực tiếp trong buổi phát sóng';

      card.appendChild(topRow);
      card.appendChild(sub);

      card.addEventListener('click', (e) => {
        e.preventDefault();
        e.stopPropagation();
        const curVid = card.getAttribute('data-vid') || getVideoId();
        if (curVid && window.VibeBridge && window.VibeBridge.openLiveChat) {
          window.VibeBridge.openLiveChat(curVid);
        }
      });

      meta.parentNode.insertBefore(card, meta.nextSibling);
    } catch (_) {}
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

  function ensureWatchLayoutClean() {
    try {
      if (!isWatchRoute() || !document.documentElement) return;
      if (document.documentElement.classList.contains('vibe-mini-mode') ||
          document.documentElement.classList.contains('vibe-pip-mode')) return;

      if (!userScrolledWatch && (Date.now() - watchEnteredAt) < 1800) {
        resetWatchScrollToTop();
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
      }
      ensureLiveChatCard();
      hideDisabledCommentsCard();
    } catch (_) {}
  }

  function hideDisabledCommentsCard() {
    try {
      const nodes = document.querySelectorAll(
        'yt-comments-entry-point-message-view-model, ytm-comments-entry-point-header-renderer'
      );
      for (let i = 0; i < nodes.length; i++) {
        const el = nodes[i];
        const txt = (el.textContent || '').toLowerCase();
        const hasSupportLink = !!el.querySelector('a[href*="support.google.com"]');
        const isTurnedOff =
          hasSupportLink ||
          txt.includes('comments are turned off') ||
          txt.includes('comments are paused') ||
          txt.includes('bình luận đã bị tắt') ||
          txt.includes('bình luận đã tắt') ||
          txt.includes('bình luận bị tắt') ||
          txt.includes('tắt tính năng bình luận');
        if (isTurnedOff) {
          const host = el.closest('ytm-item-section-renderer') ||
            el.closest('yt-video-metadata-carousel-view-model') ||
            el;
          if (host && host.style.display !== 'none') {
            host.style.setProperty('display', 'none', 'important');
          }
        }
      }
    } catch (_) {}
  }

  function syncRouteState() {
    const path = window.location.pathname || '/';
    const vid = getVideoId();
    const onWatch = !CFG.isBehindBrowse && path.startsWith('/watch');
    const onShorts = !CFG.isBehindBrowse && (path === '/shorts' || path.startsWith('/shorts/'));
    const onChannel = isChannelPath(path);
    setHtmlClass('vibe-on-watch', onWatch);
    setHtmlClass('vibe-on-shorts', onShorts);
    setHtmlClass('vibe-on-channel', onChannel);
    injectStyles();

    const routeKey = path + '|' + vid;
    if (routeKey !== lastRouteKey) {
      const wasWatch = lastRouteKey.startsWith('/watch');
      lastRouteKey = routeKey;

      const vidChanged = onWatch && vid && vid !== lastWatchVid;
      if (vidChanged || !onWatch) {
        manualQualityLocked = '';
      }
      if (onWatch && vid !== lastWatchVid) {
        hideSpaLoaderNow();
        lastWatchVid = vid;
        watchEnteredAt = Date.now();
        userScrolledWatch = false;
        resetWatchScrollToTop();
        setTimeout(ensureWatchLayoutClean, 350);
        setTimeout(ensureWatchLayoutClean, 1100);
        setTimeout(ensureWatchLayoutClean, 2200);
      } else if (!onWatch) {
        lastWatchVid = '';
        if (onShorts) {
          setHtmlClass('vibe-mini-mode', false);
          setHtmlClass('vibe-pip-mode', false);
          hideSpaLoaderNow();
          setTimeout(skipShortsAdIfActive, 180);
          setTimeout(skipShortsAdIfActive, 600);
        }
      }

      if (!CFG.isBehindBrowse) {
        try {
          if (window.VibeBridge && window.VibeBridge.onRouteChanged) {
            window.VibeBridge.onRouteChanged(onWatch, onShorts, (!wasWatch && onWatch) || !!vidChanged);
          }
        } catch (_) {}
      }
      injectHeaderIcons();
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
    window.addEventListener('yt-navigate-start', () => {
      syncRouteState();
      if (!isWatchRoute()) showSpaBarOnly();
    }, { passive: true });
    window.addEventListener('yt-navigate-finish', () => {
      syncRouteState();
      scheduleHideSpaLoader(130);
      if (isWatchRoute()) ensureWatchLayoutClean();
    }, { passive: true });
  } catch (_) {}

  // =========================================================================
  // 6A. INSTANT SPA SKELETON SHIMMER + TOP RED LOADING BAR (TrustedHTML-safe!)
  //     Eliminates the "frozen" wait when switching Channel Tabs, Shorts,
  //     Filter Chips, Home, Subscriptions, or Search!
  // =========================================================================
  let spaHideTimer = null;
  let spaFailsafeTimer = null;
  let spaActiveCount = 0;

  function ensureSpaBar() {
    if (!document.body) return null;
    let bar = document.getElementById('vibe-spa-bar');
    if (!bar) {
      bar = document.createElement('div');
      bar.id = 'vibe-spa-bar';
      const fill = document.createElement('div');
      fill.id = 'vibe-spa-bar-fill';
      bar.appendChild(fill);
      document.body.appendChild(bar);
    }
    return bar;
  }

  function makeSkelEl(cls, styleCss) {
    const d = document.createElement('div');
    d.className = cls;
    if (styleCss) d.style.cssText = styleCss;
    return d;
  }

  function buildSkeletonDom(mode) {
    const wrap = makeSkelEl('vsk-wrap');
    if (mode === 'shorts') {
      const grid = makeSkelEl('vsk-grid');
      for (let i = 0; i < 4; i++) {
        grid.appendChild(makeSkelEl('vsk-blk vsk-short'));
      }
      wrap.appendChild(grid);
    } else if (mode === 'compact') {
      for (let i = 0; i < 5; i++) {
        const row = makeSkelEl('vsk-row');
        row.appendChild(makeSkelEl('vsk-blk vsk-thumb-sm'));
        const col = makeSkelEl('vsk-col');
        col.appendChild(makeSkelEl('vsk-blk', 'height:14px;width:95%;'));
        col.appendChild(makeSkelEl('vsk-blk', 'height:14px;width:68%;'));
        col.appendChild(makeSkelEl('vsk-blk', 'height:11px;width:48%;margin-top:4px;'));
        row.appendChild(col);
        wrap.appendChild(row);
      }
    } else {
      for (let i = 0; i < 3; i++) {
        const card = makeSkelEl('vsk-feed-card');
        card.appendChild(makeSkelEl('vsk-blk vsk-thumb-lg'));
        const meta = makeSkelEl('vsk-feed-meta');
        meta.appendChild(makeSkelEl('vsk-pill vsk-avatar'));
        const col = makeSkelEl('vsk-col');
        col.appendChild(makeSkelEl('vsk-blk', 'height:14px;width:92%;'));
        col.appendChild(makeSkelEl('vsk-blk', 'height:11px;width:58%;'));
        meta.appendChild(col);
        card.appendChild(meta);
        wrap.appendChild(card);
      }
    }
    return wrap;
  }

  function showSpaBarOnly() {
    try {
      const bar = ensureSpaBar();
      if (bar) bar.classList.add('active');
      clearTimeout(spaFailsafeTimer);
      spaFailsafeTimer = setTimeout(() => hideSpaLoaderNow(), 2000);
    } catch (_) {}
  }

  function showTabSkeleton(mode, topPx, keepBottomBar) {
    try {
      if (!document.body || isWatchRoute()) return;
      showSpaBarOnly();
      let sk = document.getElementById('vibe-tab-skeleton');
      if (!sk) {
        sk = document.createElement('div');
        sk.id = 'vibe-tab-skeleton';
        document.body.appendChild(sk);
      }
      // Rebuild content only if mode changed (zero innerHTML — 100% TrustedHTML safe)
      if (sk.getAttribute('data-mode') !== mode) {
        while (sk.firstChild) sk.removeChild(sk.firstChild);
        sk.appendChild(buildSkeletonDom(mode));
        sk.setAttribute('data-mode', mode);
      }
      const safeTop = Math.max(48, Math.min(460, Math.round(topPx || 52)));
      sk.style.top = safeTop + 'px';
      sk.style.bottom = keepBottomBar ? '50px' : '0px';
      sk.classList.add('show');

      clearTimeout(spaHideTimer);
      clearTimeout(spaFailsafeTimer);
      spaFailsafeTimer = setTimeout(() => hideSpaLoaderNow(), 1800);
    } catch (_) {}
  }

  function hideSpaLoaderNow() {
    clearTimeout(spaHideTimer);
    clearTimeout(spaFailsafeTimer);
    spaActiveCount = 0;
    const bar = document.getElementById('vibe-spa-bar');
    if (bar) bar.classList.remove('active');
    const sk = document.getElementById('vibe-tab-skeleton');
    if (sk) sk.classList.remove('show');
  }

  function scheduleHideSpaLoader(delayMs) {
    clearTimeout(spaHideTimer);
    spaHideTimer = setTimeout(() => {
      if (spaActiveCount <= 0) hideSpaLoaderNow();
    }, delayMs || 140);
  }

  window.__VIBE_SPA_START__ = function() {
    spaActiveCount++;
    showSpaBarOnly();
  };
  window.__VIBE_SPA_DONE__ = function(delayMs) {
    spaActiveCount = Math.max(0, spaActiveCount - 1);
    if (spaActiveCount === 0) scheduleHideSpaLoader(delayMs || 140);
  };

  // Trigger instant skeleton at 0ms when tapping Channel Tabs, Filter Chips, or Bottom Nav!
  document.addEventListener('click', function(e) {
    try {
      if (isWatchRoute()) return;
      const target = e.target;
      if (!target || !target.closest) return;

      // 1) Channel Tabs (Home / Videos / Shorts / Live / Podcasts / Playlists)
      const tab = target.closest('yt-tab-shape, [role="tab"], a.scbrr-tab');
      if (tab) {
        const selected = tab.getAttribute('aria-selected') === 'true' ||
          tab.classList.contains('yt-tab-shape-wiz__tab--tab-selected') ||
          tab.classList.contains('selected');
        if (selected) return;
        const label = (tab.textContent || '').trim().toLowerCase();
        const barEl = tab.closest('yt-tab-group-shape, .scbrr-tabs, [role="tablist"]') || tab;
        const topPx = barEl.getBoundingClientRect().bottom + 2;
        const mode = label.includes('short') ? 'shorts' : (label.includes('home') || label.includes('trang chủ') ? 'feed' : 'compact');
        showTabSkeleton(mode, topPx, true);
        return;
      }

      // 2) Filter Chips (Latest / Popular / Oldest / All / Gaming / Live...)
      const chip = target.closest('yt-chip-cloud-chip-renderer, ytm-chip-cloud-chip-renderer, chip-shape');
      if (chip) {
        const selected = chip.getAttribute('aria-selected') === 'true' ||
          chip.classList.contains('selected') ||
          !!chip.querySelector('[aria-selected="true"], .chip-bar-chip-selected');
        if (selected) return;
        const chipBar = chip.closest('ytm-chip-cloud-renderer, yt-chip-cloud-renderer, ytm-feed-filter-chip-bar-renderer') || chip;
        const topPx = chipBar.getBoundingClientRect().bottom + 2;
        const path = window.location.pathname || '/';
        const onChannel = path.startsWith('/@') || path.startsWith('/channel/') || path.startsWith('/c/') || path.startsWith('/user/');
        showTabSkeleton(onChannel ? 'compact' : 'feed', topPx, true);
        return;
      }

      // 3) Bottom Pivot Navigation Bar (Home / Shorts / Subscriptions / You)
      const pivot = target.closest('ytm-pivot-bar-item-renderer');
      if (pivot) {
        const selected = pivot.getAttribute('aria-selected') === 'true' ||
          !!pivot.querySelector('[aria-selected="true"]');
        if (selected) return;
        const label = (pivot.textContent || '').trim().toLowerCase();
        // Shorts tab opens a full-screen vertical video player (not a 2-col grid) -> sleek top red bar only!
        if (label.includes('short') || pivot.querySelector('.pivot-shorts')) {
          showSpaBarOnly();
        } else {
          showTabSkeleton('feed', 50, true);
        }
      }
    } catch (_) {}
  }, true);

  // =========================================================================
  // 6B. WATCH PAGE: TAPPING CHANNEL / PROFILE MINIMIZES VIDEO & OPENS CHANNEL!
  //     Never kills the playing video when browsing the creator's channel.
  // =========================================================================
  if (!CFG.isBehindBrowse) {
    function isChannelOrBrowseUrl(raw) {
      if (!raw || typeof raw !== 'string') return false;
      try {
        const u = new URL(raw, window.location.origin);
        if (!u.hostname.endsWith('youtube.com')) return false;
        const p = u.pathname || '';
        return (
          p.startsWith('/@') ||
          p.startsWith('/channel/') ||
          p.startsWith('/c/') ||
          p.startsWith('/user/') ||
          p.startsWith('/playlist') ||
          p.startsWith('/feed/')
        );
      } catch (_) {
        return false;
      }
    }

    function resolveCurrentVideoChannelUrl() {
      const vid = getVideoId();
      if (vid && videoChannelCache[vid] && videoChannelCache[vid].channelId) {
        return 'https://m.youtube.com/channel/' + videoChannelCache[vid].channelId;
      }
      try {
        const ipr = window.ytInitialPlayerResponse;
        if (ipr && ipr.videoDetails && ipr.videoDetails.channelId) {
          return 'https://m.youtube.com/channel/' + ipr.videoDetails.channelId;
        }
      } catch (_) {}
      try {
        const meta = document.querySelector('ytm-slim-video-metadata-section-renderer');
        if (meta) {
          const a = meta.querySelector('a[href^="/@"], a[href^="/channel/"], a[href^="/c/"], a[href^="/user/"]');
          if (a) return new URL(a.getAttribute('href'), window.location.origin).href;
          const m = (meta.innerText || '').match(/@[A-Za-z0-9._-]{2,}/);
          if (m) return 'https://m.youtube.com/' + m[0];
        }
      } catch (_) {}
      return '';
    }

    function openChannelMinimized(url) {
      if (!url) return false;
      try {
        if (window.VibeBridge && window.VibeBridge.openChannelAndMinimize) {
          window.VibeBridge.openChannelAndMinimize(url);
          return true;
        }
      } catch (_) {}
      return false;
    }

    document.addEventListener('click', function(e) {
      const target = e.target;
      if (!target || !target.closest) return;

      // 0) Clean Shorts exit via top-left Back arrow (avoids YouTube mweb empty-feed & dead-player bugs!)
      if (isShortsRoute()) {
        const shortsBack = target.closest(
          'button.mobile-topbar-back-arrow, ' +
          'ytm-mobile-topbar-renderer button[aria-label*="Back"], ' +
          'ytm-mobile-topbar-renderer button[aria-label*="Quay lại"]'
        );
        if (shortsBack && window.VibeBridge && window.VibeBridge.exitShorts) {
          e.preventDefault();
          e.stopPropagation();
          e.stopImmediatePropagation();
          window.VibeBridge.exitShorts();
          return;
        }
        return;
      }

      if (!isWatchRoute()) return;
      if (document.documentElement &&
          (document.documentElement.classList.contains('vibe-mini-mode') ||
           document.documentElement.classList.contains('vibe-pip-mode'))) return;

      // 0b) Tapping a Shorts card while watching a long video -> clean full load (avoids Watch/Shorts player collision!)
      const shortsAnchor = target.closest('a[href*="/shorts"]');
      if (shortsAnchor) {
        const sHref = shortsAnchor.getAttribute('href') || shortsAnchor.href;
        try {
          const full = new URL(sHref, window.location.origin).href;
          if (window.VibeBridge && window.VibeBridge.openShortsClean) {
            e.preventDefault();
            e.stopPropagation();
            e.stopImmediatePropagation();
            window.VibeBridge.openShortsClean(full);
            return;
          }
        } catch (_) {}
      }

      // 1) Explicit <a href="/@..."> or <a href="/channel/..."> (related videos, comments, description)
      const anchor = target.closest('a[href]');
      if (anchor) {
        const href = anchor.getAttribute('href') || anchor.href;
        if (isChannelOrBrowseUrl(href)) {
          try {
            const full = new URL(href, window.location.origin).href;
            if (openChannelMinimized(full)) {
              e.preventDefault();
              e.stopPropagation();
              e.stopImmediatePropagation();
              return;
            }
          } catch (_) {}
        }
      }

      // 2) Modern YouTube mobile Watch channel avatar bar (YT-CHANNEL-BAR-HEADER-VIEW-MODEL — no <a> tag!)
      //    Make sure we do NOT hijack the Subscribe button next to it!
      if (target.closest('yt-channel-bar-header-view-model, .slim-owner-icon-and-title, .slim-owner-bylines')) {
        if (target.closest('ytm-subscribe-button-renderer, button[aria-label*="Subscribe"], button[aria-label*="Đăng ký"]')) {
          return;
        }
        const chUrl = resolveCurrentVideoChannelUrl();
        if (openChannelMinimized(chUrl)) {
          e.preventDefault();
          e.stopPropagation();
          e.stopImmediatePropagation();
          return;
        }
      }

      // 3) Channel card inside the Description engagement panel
      if (target.closest('panel-container .ytVideoDescriptionInfocardsSectionRendererHost, panel-container ytm-video-description-infocards-section-renderer')) {
        if (target.closest('button')) return;
        const chUrl = resolveCurrentVideoChannelUrl();
        if (openChannelMinimized(chUrl)) {
          e.preventDefault();
          e.stopPropagation();
          e.stopImmediatePropagation();
        }
      }
    }, true);
  }

  // =========================================================================
  // 7. HEADER CONTROLS (100% TrustedHTML-Safe DOM SVGs!)
  // =========================================================================
  function triggerHeaderBack(isChannel) {
    try {
      if (window.VibeBridge && window.VibeBridge.navigateBack) {
        window.VibeBridge.navigateBack(!!CFG.isBehindBrowse, !!isChannel);
        return;
      }
    } catch (_) {}
    if (window.history.length > 1) {
      history.back();
    } else {
      window.location.href = 'https://m.youtube.com/';
    }
  }

  function injectHeaderIcons() {
    try {
      const rawPath = window.location.pathname || '/';
      const cleanPath = rawPath.replace(/\/+$/, '') || '/';
      const onChannel = isChannelPath(cleanPath);
      setHtmlClass('vibe-on-channel', onChannel);

      // 1) Dedicated fixed topbar on document.body for Channel pages (always on top & 100% clickable!)
      if (document.body && !document.getElementById('vibe-channel-topbar')) {
        const bar = document.createElement('div');
        bar.id = 'vibe-channel-topbar';
        const chBack = document.createElement('button');
        chBack.id = 'vibe-channel-back-btn';
        chBack.type = 'button';
        chBack.title = 'Quay lại';
        chBack.setAttribute('aria-label', 'Quay lại');
        chBack.appendChild(makeSvgIcon(['M19 12H5', 'm12 19-7-7 7-7'], 22, 2.1));
        chBack.addEventListener('click', (e) => {
          e.stopPropagation();
          e.preventDefault();
          e.stopImmediatePropagation();
          triggerHeaderBack(true);
        });
        bar.appendChild(chBack);
        document.body.appendChild(bar);
      }

      // 2) Non-channel sub-pages (e.g. History, Playlists, All Channels) get inline back button inside <header>
      const isRootTab =
        cleanPath === '/' ||
        cleanPath.startsWith('/watch') ||
        cleanPath.startsWith('/shorts') ||
        cleanPath === '/feed/subscriptions' ||
        cleanPath === '/feed/library' ||
        cleanPath === '/feed/you' ||
        cleanPath === '/feed/account' ||
        cleanPath === '/account' ||
        cleanPath === '/results';
      const needsInlineSubBack = !isRootTab && !onChannel;

      const topbarHeader = document.querySelector('ytm-mobile-topbar-renderer header, header.mobile-topbar-header');
      let subBack = document.getElementById('vibe-subpage-back-btn');
      if (!needsInlineSubBack) {
        if (subBack) subBack.remove();
      } else if (topbarHeader) {
        if (!subBack) {
          subBack = document.createElement('button');
          subBack.id = 'vibe-subpage-back-btn';
          subBack.type = 'button';
          subBack.title = 'Quay lại';
          subBack.style.cssText = 'background:transparent;border:none;width:44px;height:44px;padding:0;display:inline-flex;align-items:center;justify-content:center;color:#f4f4f5;cursor:pointer;flex-shrink:0;';
          subBack.appendChild(makeSvgIcon(['M19 12H5', 'm12 19-7-7 7-7'], 22, 2.1));
          subBack.addEventListener('click', (e) => {
            e.stopPropagation();
            e.preventDefault();
            triggerHeaderBack(false);
          });
        }
        if (subBack.parentNode !== topbarHeader || topbarHeader.firstChild !== subBack) {
          topbarHeader.insertBefore(subBack, topbarHeader.firstChild);
        }
        subBack.style.display = 'inline-flex';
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

      if (!CFG.isBehindBrowse && document.body && !document.getElementById('vibe-watch-timer')) {
        const wt = document.createElement('button');
        wt.id = 'vibe-watch-timer';
        wt.type = 'button';
        wt.title = 'Hẹn giờ tắt ứng dụng';
        const dot = document.createElement('span');
        dot.className = 'vwt-dot';
        const icon = makeSvgIcon(['M12 21a8 8 0 1 0 -8 -8 8 8 0 0 0 8 8z', 'M12 9v4l2.5 1.5', 'M9 2h6'], 16, 2.0);
        const lbl = document.createElement('span');
        lbl.className = 'vwt-lbl';
        lbl.textContent = '';
        wt.appendChild(dot);
        wt.appendChild(icon);
        wt.appendChild(lbl);
        wt.addEventListener('click', (e) => {
          e.stopPropagation();
          e.preventDefault();
          try {
            if (window.VibeBridge && window.VibeBridge.openSleepTimer) window.VibeBridge.openSleepTimer();
          } catch (_) {}
        });
        document.body.appendChild(wt);
      }
    } catch (_) {}
  }

  // =========================================================================
  // 7B. OFFICIAL YOUTUBE-STYLE SEARCH ENHANCER (History clock / Search icon,
  //     diagonal insert arrow ↖ on history rows, long-press to remove, Search key)
  // =========================================================================
  let searchObserverStarted = false;
  let isEnhancingSearch = false;
  let searchEnhanceQueued = false;
  const observedSearchHosts = new WeakSet();

  function makeHistoryClockSvg() {
    // Official YouTube-style counterclockwise history clock icon (TrustedHTML-safe SVG!)
    return makeSvgIcon([
      'M3 12a9 9 0 1 0 3-6.7L3 8',
      'M3 3v5h5',
      'M12 7v5l3.5 2'
    ], 21, 1.85);
  }

  function makeSearchGlassSvg() {
    return makeSvgIcon([
      'M11 19a8 8 0 1 0 0-16 8 8 0 0 0 0 16z',
      'm21 21-4.35-4.35'
    ], 20, 1.85);
  }

  function makeDiagonalInsertSvg() {
    const ns = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('width', '24');
    svg.setAttribute('height', '24');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'currentColor');
    const p = document.createElementNS(ns, 'path');
    p.setAttribute('d', 'M16 5H5v11a1 1 0 102 0V8.414l10.293 10.293a1 1 0 101.414-1.414L8.414 7H16a1 1 0 100-2Z');
    svg.appendChild(p);
    return svg;
  }

  function enhanceSearchSuggestions() {
    if (isEnhancingSearch) return;
    isEnhancingSearch = true;
    try {
      const inp = document.querySelector('yt-searchbox input.ytSearchboxComponentInput');
      if (inp) {
        if (inp.getAttribute('enterkeyhint') !== 'search') {
          inp.setAttribute('enterkeyhint', 'search');
        }
      }

      const box = document.querySelector('.ytSearchboxComponentSuggestionsContainer');
      if (!box || box.hidden) return;

      const rows = box.querySelectorAll('.ytSuggestionComponentSuggestion');
      for (let i = 0; i < rows.length; i++) {
        const row = rows[i];
        const removeLink = row.querySelector('.ytSuggestionComponentRemoveLink');
        const isHistory = row.classList.contains('ytSuggestionComponentPersonalizedSuggestion') || !!removeLink;
        const kind = isHistory ? 'history' : 'search';

        // 1) Left monochrome icon (History clock ↺ vs Search glass 🔍)
        let iconWrap = row.querySelector(':scope > .vibe-sugg-icon');
        if (!iconWrap) {
          iconWrap = document.createElement('span');
          iconWrap.className = 'vibe-sugg-icon';
          row.insertBefore(iconWrap, row.firstChild);
        }
        if (iconWrap.getAttribute('data-kind') !== kind) {
          while (iconWrap.firstChild) iconWrap.removeChild(iconWrap.firstChild);
          iconWrap.appendChild(isHistory ? makeHistoryClockSvg() : makeSearchGlassSvg());
          iconWrap.setAttribute('data-kind', kind);
          row.classList.remove('vibe-show-remove');
        }

        // 2) Right diagonal insert arrow (↖) on history rows (YouTube already adds it on autocomplete rows!)
        const rightBox = row.querySelector('.ytSuggestionComponentRightContainer') || row;
        const hasNativeArrow = !!row.querySelector('.ytSuggestionComponentQueryBuilderButton');
        let fillBtn = row.querySelector('.vibe-sugg-fill');

        if (isHistory && !hasNativeArrow) {
          if (!fillBtn) {
            fillBtn = document.createElement('button');
            fillBtn.type = 'button';
            fillBtn.className = 'vibe-sugg-fill';
            fillBtn.setAttribute('aria-label', 'Điền vào ô tìm kiếm');
            fillBtn.appendChild(makeDiagonalInsertSvg());
            fillBtn.addEventListener('click', (ev) => {
              ev.preventDefault();
              ev.stopPropagation();
              ev.stopImmediatePropagation();
              const txtEl = row.querySelector('.ytSuggestionComponentText');
              const q = ((txtEl && (txtEl.getAttribute('aria-label') || txtEl.textContent)) || '').trim();
              const input = document.querySelector('yt-searchbox input.ytSearchboxComponentInput');
              if (input && q) {
                input.focus();
                input.value = q + ' ';
                input.dispatchEvent(new Event('input', { bubbles: true }));
              }
            });
            rightBox.appendChild(fillBtn);
          }
        } else if (fillBtn) {
          fillBtn.remove();
        }

        // 3) Long-press on a history row reveals a clean monochrome "Xóa" pill (zero ugly blue "Remove"!)
        if (isHistory && removeLink && !row.__vibeLpBound) {
          row.__vibeLpBound = true;
          let lpTimer = null;
          row.addEventListener('touchstart', () => {
            clearTimeout(lpTimer);
            lpTimer = setTimeout(() => {
              const allShown = box.querySelectorAll('.ytSuggestionComponentSuggestion.vibe-show-remove');
              for (let j = 0; j < allShown.length; j++) {
                if (allShown[j] !== row) allShown[j].classList.remove('vibe-show-remove');
              }
              row.classList.toggle('vibe-show-remove');
            }, 480);
          }, { passive: true });
          const clearLp = () => clearTimeout(lpTimer);
          row.addEventListener('touchmove', clearLp, { passive: true });
          row.addEventListener('touchend', clearLp, { passive: true });
          row.addEventListener('touchcancel', clearLp, { passive: true });
        }
      }
    } catch (_) {
    } finally {
      isEnhancingSearch = false;
    }
  }

  function scheduleSearchEnhance() {
    if (searchEnhanceQueued) return;
    searchEnhanceQueued = true;
    requestAnimationFrame(() => {
      searchEnhanceQueued = false;
      enhanceSearchSuggestions();
    });
  }

  function startSearchObserver() {
    if (searchObserverStarted || !document.body) return;
    searchObserverStarted = true;
    try {
      const obs = new MutationObserver(() => {
        if (isEnhancingSearch) return;
        attachSearchHost(obs);
        scheduleSearchEnhance();
      });

      function attachSearchHost(observer) {
        const box = document.querySelector('.ytSearchboxComponentSuggestionsContainer');
        if (box && !observedSearchHosts.has(box)) {
          observedSearchHosts.add(box);
          observer.observe(box, {
            childList: true,
            subtree: true,
            attributes: true,
            attributeFilter: ['hidden', 'class']
          });
        }
        const hdr = document.querySelector('ytm-mobile-topbar-renderer header');
        if (hdr && !observedSearchHosts.has(hdr)) {
          observedSearchHosts.add(hdr);
          observer.observe(hdr, {
            attributes: true,
            attributeFilter: ['data-mode']
          });
        }
      }

      attachSearchHost(obs);
      document.addEventListener('click', (e) => {
        if (e.target && e.target.closest && e.target.closest('ytm-mobile-topbar-renderer, yt-searchbox')) {
          setTimeout(() => {
            attachSearchHost(obs);
            enhanceSearchSuggestions();
          }, 80);
          setTimeout(enhanceSearchSuggestions, 260);
        }
      }, true);
    } catch (_) {}
  }

  // =========================================================================
  // 8. VIDEO GESTURES: DEBOUNCED SMOOTH ±10s SEEK & HOLD 2x (Swipe-down is native Kotlin 90fps!)
  // =========================================================================
  let lastTapTime = 0, lastTapSide = '', accumSeek = 0, seekHideTimer = null;
  let seekCommitTimer = null, seekPendingTarget = null, lastVibeDoubleTapAt = 0;
  let longPressTimer = null, isBoosting2x = false, savedRate = 1.0;
  let touchStartX = 0, touchStartY = 0;

  function smoothSeekTo(targetSec) {
    try {
      const v = getActiveVideo();
      const dur = (v && isFinite(v.duration) && v.duration > 0) ? v.duration : NaN;
      const clamped = isFinite(dur) ? Math.max(0, Math.min(dur, targetSec)) : Math.max(0, targetSec);
      const mp = document.getElementById('movie_player');
      if (mp && typeof mp.seekTo === 'function') {
        mp.seekTo(clamped, true);
        return;
      }
      if (v) {
        if (typeof v.fastSeek === 'function') {
          try { v.fastSeek(clamped); return; } catch (_) {}
        }
        v.currentTime = clamped;
      }
    } catch (_) {}
  }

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

    // Suppress YouTube's built-in click/HUD toggle right after our double-tap seek
    // so rapid +10s/+20s/+30s taps never double-seek or flash the controls overlay!
    document.addEventListener('click', function(e) {
      if (Date.now() - lastVibeDoubleTapAt < 430 && isWatchRoute()) {
        if (e.target && e.target.closest &&
            e.target.closest('#player-container-id, .player-container, #movie_player')) {
          e.preventDefault();
          e.stopPropagation();
          e.stopImmediatePropagation();
        }
      }
    }, true);

    document.addEventListener('touchstart', function(e) {
      if (!isWatchRoute() || e.touches.length !== 1) return;
      syncEngagementPanelState();
      syncWebOverlayState();
      if (document.documentElement &&
          (document.documentElement.classList.contains('vibe-pip-mode') ||
           document.documentElement.classList.contains('vibe-mini-mode') ||
           document.documentElement.classList.contains('vibe-panel-fullscreen') ||
           document.documentElement.classList.contains('vibe-web-overlay-open'))) return;

      const video = getActiveVideo();
      if (!video) return;
      const rect = video.getBoundingClientRect();
      const t = e.touches[0];

      if (t.clientY > rect.bottom) {
        userScrolledWatch = true;
        return;
      }

      if (t.clientX < rect.left || t.clientX > rect.right ||
          t.clientY < rect.top || t.clientY > (rect.bottom - 24)) return;
      if (e.target && e.target.closest && e.target.closest('#vibe-watch-collapse, #vibe-watch-timer, button, a, input, [role="slider"]')) return;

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
      if (side !== 'center' && side === lastTapSide && (now - lastTapTime) < 350) {
        clearTimeout(longPressTimer);
        const delta = side === 'right' ? 10 : -10;
        if (isFinite(video.duration) && video.duration > 0) {
          const mp = document.getElementById('movie_player');
          const curTime = (seekPendingTarget !== null)
            ? seekPendingTarget
            : ((mp && typeof mp.getCurrentTime === 'function') ? mp.getCurrentTime() : video.currentTime);
          seekPendingTarget = Math.max(0, Math.min(video.duration, curTime + delta));
          accumSeek += delta;
          lastVibeDoubleTapAt = now;
          showSeekFeedback(video, side, accumSeek);

          // Debounce rapid multi-taps (+10s -> +20s -> +30s) into ONE clean keyframe seek!
          clearTimeout(seekCommitTimer);
          const commitVal = seekPendingTarget;
          seekCommitTimer = setTimeout(() => {
            seekPendingTarget = null;
            smoothSeekTo(commitVal);
          }, 210);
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
      if (isWatchRoute()) {
        setTimeout(syncEngagementPanelState, 120);
        setTimeout(syncEngagementPanelState, 420);
        setTimeout(syncWebOverlayState, 80);
        setTimeout(syncWebOverlayState, 240);
      }
      if (isBoosting2x) {
        isBoosting2x = false;
        const v = getActiveVideo();
        if (v) v.playbackRate = savedRate;
        const sb = document.getElementById('vibe-speed-badge');
        if (sb) sb.style.display = 'none';
      }
    }
    document.addEventListener('touchend', endTouch, { passive: true });
    document.addEventListener('touchcancel', endTouch, { passive: true });

    // Immediate burst-sync when tapping player settings / quality / more-options controls
    // (ensures native Live Chat yields within 1 frame so Video Quality & Settings menus appear on top!)
    document.addEventListener('click', function(e) {
      if (!isWatchRoute()) return;
      const t = e.target;
      const hitSettings = !!(t && t.closest && t.closest(
        '.player-settings-icon, .ytp-settings-button, #player-control-overlay, ' +
        'ytm-custom-control, bottom-sheet-container, .dialog-container, .dialog, ' +
        'c3-overlay, ytw-scrim, button[aria-label*="Settings"], button[aria-label*="Cài đặt"], ' +
        'button[aria-label*="Quality"], button[aria-label*="Chất lượng"], ' +
        'button[aria-label*="More options"], button[aria-label*="Tùy chọn khác"]'
      ));
      if (hitSettings || lastWebOverlayOpen) {
        setTimeout(syncWebOverlayState, 16);
        setTimeout(syncWebOverlayState, 90);
        setTimeout(syncWebOverlayState, 220);
        setTimeout(syncWebOverlayState, 420);
      }
    }, true);
  }

  // =========================================================================
  // 8B. REAL-TIME ENGAGEMENT PANEL & VIDEO SETTINGS OVERLAY STATE
  //     Detects YouTube bottom sheets, dialogs & quality pickers so native
  //     Live Chat yields cleanly while user adjusts video resolution/settings!
  // =========================================================================
  let lastPanelKey = '';
  let lastWebOverlayOpen = false;
  let liveChatOpenFlag = false;
  let manualQualityLocked = '';
  let panelObserverStarted = false;
  const observedOverlayHosts = new WeakSet();

  function collectPlayerSettings() {
    const out = {
      curQuality: 'auto',
      curQualityLabel: 'Tự động',
      isAuto: !manualQualityLocked,
      qualities: [],
      curRate: 1.0,
      rates: [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2],
      loop: false,
      captions: [],
      activeCaptionCode: '',
      activeCaptionLabel: ''
    };
    try {
      const mp = document.getElementById('movie_player');
      const v = getActiveVideo();
      if (v) {
        out.loop = !!v.loop;
        if (isFinite(v.playbackRate) && v.playbackRate > 0) out.curRate = v.playbackRate;
      }
      if (mp) {
        if (typeof mp.getPlaybackQuality === 'function') {
          out.curQuality = mp.getPlaybackQuality() || 'auto';
        }
        if (typeof mp.getPlaybackQualityLabel === 'function') {
          out.curQualityLabel = mp.getPlaybackQualityLabel() || out.curQuality;
        }
        if (typeof mp.getPlaybackRate === 'function') {
          const r = mp.getPlaybackRate();
          if (isFinite(r) && r > 0) out.curRate = r;
        }
        if (typeof mp.getAvailablePlaybackRates === 'function') {
          const rs = mp.getAvailablePlaybackRates();
          if (Array.isArray(rs) && rs.length > 0) out.rates = rs;
        }
        const seenQ = Object.create(null);
        if (typeof mp.getAvailableQualityData === 'function') {
          const qd = mp.getAvailableQualityData();
          if (Array.isArray(qd)) {
            for (let i = 0; i < qd.length; i++) {
              const item = qd[i];
              if (!item || !item.quality || item.quality === 'auto') continue;
              if (item.isPlayable === false) continue;
              const key = item.quality + '|' + (item.qualityLabel || '');
              if (seenQ[key]) continue;
              seenQ[key] = true;
              out.qualities.push({
                quality: String(item.quality),
                label: String(item.qualityLabel || item.quality)
              });
            }
          }
        }
        if (out.qualities.length === 0 && typeof mp.getAvailableQualityLevels === 'function') {
          const labelMap = {
            highres: '4K', hd2160: '2160p', hd1440: '1440p',
            hd1080: '1080p', hd720: '720p', large: '480p',
            medium: '360p', small: '240p', tiny: '144p'
          };
          const ql = mp.getAvailableQualityLevels();
          if (Array.isArray(ql)) {
            for (let i = 0; i < ql.length; i++) {
              const q = ql[i];
              if (!q || q === 'auto' || seenQ[q]) continue;
              seenQ[q] = true;
              out.qualities.push({ quality: String(q), label: labelMap[q] || String(q) });
            }
          }
        }
        if (typeof mp.getOption === 'function') {
          const tracks = mp.getOption('captions', 'tracklist');
          if (Array.isArray(tracks)) {
            for (let i = 0; i < tracks.length; i++) {
              const tr = tracks[i];
              if (!tr || !tr.languageCode) continue;
              out.captions.push({
                code: String(tr.languageCode),
                kind: String(tr.kind || ''),
                name: String(tr.displayName || tr.languageName || tr.languageCode)
              });
            }
          }
          const curTr = mp.getOption('captions', 'track');
          if (curTr && curTr.languageCode) {
            out.activeCaptionCode = String(curTr.languageCode);
            out.activeCaptionLabel = String(curTr.displayName || curTr.languageName || curTr.languageCode);
          }
        }
      }
    } catch (_) {}
    return out;
  }

  // When Live Chat is open, intercept player Settings gear tap BEFORE YouTube's web sheet opens
  // so VibeTube opens a Native Android Video Settings sheet ON TOP OF Live Chat (never hides chat!)
  if (!CFG.isBehindBrowse) {
    document.addEventListener('click', function(e) {
      if (!liveChatOpenFlag || !isWatchRoute()) return;
      const t = e.target;
      if (!t || !t.closest) return;
      const settingsBtn = t.closest(
        '.player-settings-icon, .ytp-settings-button, ' +
        'ytm-custom-control button[aria-label*="Playback Settings"], ' +
        'ytm-custom-control button[aria-label*="Settings"], ' +
        'ytm-custom-control button[aria-label*="Cài đặt"], ' +
        '#player-control-container button[aria-label*="Playback Settings"], ' +
        '#player-control-container button[aria-label*="Settings"], ' +
        '#player-control-container button[aria-label*="Cài đặt"]'
      );
      if (!settingsBtn) return;
      e.preventDefault();
      e.stopPropagation();
      e.stopImmediatePropagation();
      try {
        if (window.VibeBridge && window.VibeBridge.openVideoSettingsSheet) {
          window.VibeBridge.openVideoSettingsSheet(JSON.stringify(collectPlayerSettings()));
        }
      } catch (_) {}
    }, true);
  }

  function isVisibleOverlayEl(el) {
    if (!el || !el.isConnected) return false;
    if (el.hidden || el.getAttribute('aria-hidden') === 'true') return false;
    try {
      const cs = getComputedStyle(el);
      if (cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity || '1') <= 0.01) {
        return false;
      }
      const r = el.getBoundingClientRect();
      const vw = window.innerWidth || 500;
      const vh = window.innerHeight || 900;
      return r.width > 24 && r.height > 24 && r.bottom > 4 && r.top < (vh - 4) && r.right > 4 && r.left < (vw - 4);
    } catch (_) {
      return false;
    }
  }

  function detectWebOverlayOpen() {
    if (CFG.isBehindBrowse || !isWatchRoute()) return false;
    try {
      const b = document.body;
      const de = document.documentElement;
      if (b && (b.hasAttribute('bottom-sheet-open') ||
                b.hasAttribute('bottom-sheet-overlay-body-open') ||
                b.hasAttribute('modal-open-body'))) {
        return true;
      }
      if (de && (de.hasAttribute('bottom-sheet-open') ||
                 de.hasAttribute('bottom-sheet-overlay-body-open') ||
                 de.hasAttribute('modal-open-body'))) {
        return true;
      }

      const mp = document.getElementById('movie_player');
      if (mp && (mp.classList.contains('ytp-settings-shown') || mp.classList.contains('ytp-menu-shown'))) {
        return true;
      }

      // Any visible child inside ANY YouTube bottom-sheet-container (m.youtube.com mounts 2 of them!)
      const bscs = document.querySelectorAll('bottom-sheet-container');
      for (let bIdx = 0; bIdx < bscs.length; bIdx++) {
        const bsc = bscs[bIdx];
        if (!bsc || bsc.hidden || !bsc.children || bsc.children.length === 0) continue;
        for (let i = 0; i < bsc.children.length; i++) {
          if (isVisibleOverlayEl(bsc.children[i])) return true;
        }
      }

      // Specific C3 / Wiz / Scrim / Modal / Player Settings overlay selectors
      const nodes = document.querySelectorAll(
        'c3-overlay.bottom-sheet-overlay, ' +
        'c3-overlay.bottom-sheet-overlay-scrim, ' +
        'body > c3-overlay, ' +
        '.ytWebScrimHostBottomSheet, ' +
        '.ytWebScrimDialogContainer, ' +
        '.YtmBottomSheetOverlayRendererScrimContainer, ' +
        '.ytSpecBottomSheetLayoutHost, ' +
        'bottom-sheet-layout, ' +
        '.dialog-container .dialog, ' +
        '.dialog.modern-dialog, ' +
        '.ytSpecDialogLayoutHost, ' +
        'ytm-dialog, ' +
        'dialog[open], ' +
        '.ytp-popup.ytp-settings-menu, ' +
        '[role="dialog"], ' +
        '[aria-modal="true"]'
      );
      for (let i = 0; i < nodes.length; i++) {
        const n = nodes[i];
        if (n.id && n.id.startsWith('vibe-')) continue;
        if (n.classList && n.classList.contains('error-screen-interstitial')) continue;
        if (n.closest && n.closest('ytm-custom-control, .error-screen-interstitial, #vibe-watch-collapse, #vibe-watch-timer')) continue;
        if (isVisibleOverlayEl(n)) return true;
      }

      // Also yield if an engagement panel is explicitly open
      if (b && b.hasAttribute('engagement-panel-open')) {
        const sr = document.querySelector('panel-container ytm-engagement-panel-section-list-renderer');
        if (sr && isVisibleOverlayEl(sr)) return true;
      }
    } catch (_) {}
    return false;
  }

  function syncWebOverlayState(force) {
    try {
      if (CFG.isBehindBrowse) return;
      const open = detectWebOverlayOpen();
      setHtmlClass('vibe-web-overlay-open', open);
      if (force || open !== lastWebOverlayOpen) {
        lastWebOverlayOpen = open;
        if (window.VibeBridge && window.VibeBridge.onWebOverlayState) {
          window.VibeBridge.onWebOverlayState(open);
        }
      }
    } catch (_) {}
  }

  function syncEngagementPanelState() {
    try {
      if (CFG.isBehindBrowse) return;
      const onWatch = isWatchRoute();
      let isOpen = false;
      let isFull = false;
      if (onWatch) {
        const sr = document.querySelector('panel-container ytm-engagement-panel-section-list-renderer');
        const hasOpenAttr = !!(document.body && document.body.hasAttribute('engagement-panel-open'));
        isOpen = hasOpenAttr || !!sr;
        if (sr && sr.classList.contains('is-fullscreen')) {
          isFull = true;
        } else if (isOpen) {
          const cont = document.querySelector('panel-container .engagement-panel-container');
          if (cont && cont.getBoundingClientRect().top < 150) isFull = true;
        }
      }
      setHtmlClass('vibe-panel-fullscreen', isFull);
      const key = (isOpen ? '1' : '0') + '|' + (isFull ? '1' : '0');
      if (key !== lastPanelKey) {
        lastPanelKey = key;
        if (window.VibeBridge && window.VibeBridge.onEngagementPanelState) {
          window.VibeBridge.onEngagementPanelState(isOpen, isFull);
        }
      }
    } catch (_) {}
  }

  function startPanelObserver() {
    if (CFG.isBehindBrowse || panelObserverStarted || !document.body) return;
    panelObserverStarted = true;
    try {
      let panelSyncQueued = false;
      const obs = new MutationObserver(() => {
        if (!isWatchRoute() && !lastWebOverlayOpen && (lastPanelKey === '' || lastPanelKey === '0|0')) {
          return;
        }
        if (panelSyncQueued) return;
        panelSyncQueued = true;
        requestAnimationFrame(() => {
          panelSyncQueued = false;
          attachDynamicOverlayHosts(obs);
          syncEngagementPanelState();
          syncWebOverlayState();
        });
      });

      function attachDynamicOverlayHosts(observer) {
        const hosts = document.querySelectorAll('panel-container, bottom-sheet-container, dialog-container, .dialog-container');
        for (let i = 0; i < hosts.length; i++) {
          const h = hosts[i];
          if (!observedOverlayHosts.has(h)) {
            observedOverlayHosts.add(h);
            observer.observe(h, {
              childList: true,
              subtree: true,
              attributes: true,
              attributeFilter: ['class', 'style', 'hidden', 'aria-hidden', 'visibility']
            });
          }
        }
        const appEl = document.querySelector('ytm-app');
        if (appEl && !observedOverlayHosts.has(appEl)) {
          observedOverlayHosts.add(appEl);
          observer.observe(appEl, { childList: true });
        }
      }

      obs.observe(document.body, {
        childList: true,
        attributes: true,
        attributeFilter: [
          'engagement-panel-open',
          'draggable-engagement-panel',
          'bottom-sheet-open',
          'bottom-sheet-overlay-body-open',
          'modal-open-body'
        ]
      });
      if (document.documentElement) {
        obs.observe(document.documentElement, {
          attributes: true,
          attributeFilter: ['bottom-sheet-open', 'bottom-sheet-overlay-body-open', 'modal-open-body']
        });
      }
      attachDynamicOverlayHosts(obs);
    } catch (_) {}
  }

  // =========================================================================
  // 9. LIGHTWEIGHT 800ms HEARTBEAT (Zero crashes, zero layout thrash!)
  // =========================================================================
  let lastVideoId = '', unmutedId = '', sponsorSegments = [], lastStateKey = '', readySentId = '';
  let userPaused = false;
  let pipResumeUntil = 0;
  let lastPlayingAt = 0;
  let hookedVideoEl = null;
  let sleepEndOfVideoArmed = false;
  let sleepEndedNotifiedVid = '';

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

  function notifyVideoReadyNow() {
    const vid = getVideoId();
    if (!vid || readySentId === vid) return;
    readySentId = vid;
    if (isWatchRoute()) ensureWatchLayoutClean();
    syncWebMediaSessionHandlers();
    try { if (window.VibeBridge && window.VibeBridge.onVideoReady) window.VibeBridge.onVideoReady(); } catch (_) {}
  }

  function bindVideoPauseGuard(video) {
    if (!video || hookedVideoEl === video) return;
    hookedVideoEl = video;
    video.addEventListener('playing', notifyVideoReadyNow, { passive: true });
    video.addEventListener('loadeddata', notifyVideoReadyNow, { passive: true });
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
    video.addEventListener('ended', () => {
      if (sleepEndOfVideoArmed && isWatchRoute()) {
        try { video.pause(); } catch (_) {}
        const vid = getVideoId() || 'ended';
        if (sleepEndedNotifiedVid !== vid) {
          sleepEndedNotifiedVid = vid;
          try { if (window.VibeBridge && window.VibeBridge.onVideoEnded) window.VibeBridge.onVideoEnded(); } catch (_) {}
        }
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

  let lastProgressPosMs = -1;
  let lastShortsAdSkipAt = 0;

  function isElementShortsAd(container) {
    if (!container) return false;
    if (container.querySelector(
      'ad-slot-renderer, ytm-ad-slot-renderer, ytm-promoted-sparkles-web-renderer, ' +
      'ytm-ad-badge-renderer, ad-badge-view-model, .ad-showing, .ad-interrupting, ' +
      'ytm-reel-player-overlay-renderer[is-ad], reel-player-overlay-renderer[is-ad], ' +
      'a[href*="googleadservices.com"], a[href*="doubleclick.net"]'
    )) {
      return true;
    }
    try {
      const badges = container.querySelectorAll('span, badge-shape, .yt-badge-shape__text, [class*="badge"]');
      for (let i = 0; i < badges.length && i < 40; i++) {
        const t = (badges[i].textContent || '').trim().toLowerCase();
        if (t === 'sponsored' || t === 'được tài trợ' || t === 'quảng cáo') return true;
      }
    } catch (_) {}
    return false;
  }

  function skipShortsAdIfActive() {
    if (!CFG.adBlock || CFG.isBehindBrowse) return false;
    const p = window.location.pathname || '';
    if (!(p === '/shorts' || p.startsWith('/shorts/'))) return false;

    const now = Date.now();
    if (now - lastShortsAdSkipAt < 550) return false;

    let activeItem = document.querySelector('ytm-reel-video-renderer[is-active], .reel-video-in-sequence[is-active]');
    if (!activeItem) {
      const items = document.querySelectorAll('ytm-reel-video-renderer, .reel-video-in-sequence');
      let bestDist = 99999;
      for (let i = 0; i < items.length; i++) {
        const d = Math.abs(items[i].getBoundingClientRect().top);
        if (d < bestDist) {
          bestDist = d;
          activeItem = items[i];
        }
      }
    }
    if (!activeItem || !isElementShortsAd(activeItem)) return false;

    lastShortsAdSkipAt = now;
    try {
      const v = activeItem.querySelector('video') || getActiveVideo();
      if (v) {
        v.muted = true;
        v.pause();
      }
    } catch (_) {}
    notifyAdBlocked(1);

    // Advance cleanly to the next Short!
    const nextBtn = document.querySelector(
      '#navigation-button-down button, button[aria-label*="Next video"], button[aria-label*="Video tiếp theo"]'
    );
    if (nextBtn) {
      nextBtn.click();
      return true;
    }
    const nextEl = activeItem.nextElementSibling;
    if (nextEl && nextEl.scrollIntoView) {
      try {
        nextEl.scrollIntoView({ behavior: 'instant', block: 'start' });
        return true;
      } catch (_) {}
    }
    const scroller = activeItem.closest('#shorts-container, ytm-shorts, .reel-video-in-sequence-scroller') || document.scrollingElement;
    if (scroller) {
      scroller.scrollTop += (window.innerHeight || 720);
      return true;
    }
    return false;
  }

  function getActiveVideo() {
    const videos = document.querySelectorAll('video');
    if (!videos.length) return null;
    if (videos.length === 1) return videos[0];
    let best = null;
    let bestScore = -1;
    const vh = window.innerHeight || 800;
    for (let i = 0; i < videos.length; i++) {
      const v = videos[i];
      const r = v.getBoundingClientRect();
      const visH = Math.max(0, Math.min(r.bottom, vh) - Math.max(r.top, 0));
      let score = visH;
      if (!v.paused && !v.ended && v.readyState >= 2) score += 10000;
      if (v.src || v.currentSrc) score += 1000;
      if (score > bestScore) {
        bestScore = score;
        best = v;
      }
    }
    return best || videos[0];
  }

  function lightweightTick() {
    try {
      syncRouteState();
      const onWatch = isWatchRoute();
      if (!onWatch || !document.getElementById('vibe-watch-collapse')) {
        injectHeaderIcons();
      }
      if (CFG.isBehindBrowse) return;

      if (onWatch) {
        syncEngagementPanelState();
        syncWebOverlayState();
        ensureWatchLayoutClean();
      } else {
        if (lastWebOverlayOpen) syncWebOverlayState();
        const lcc = document.getElementById('vibe-livechat-card');
        if (lcc) lcc.remove();
        if (skipShortsAdIfActive()) return;
      }

      const video = getActiveVideo();
      const vid = getVideoId();

      if (vid && vid !== lastVideoId) {
        lastVideoId = vid;
        lastProgressPosMs = -1;
        fetchSponsor(vid);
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

        if (sleepEndOfVideoArmed && onWatch && isFinite(video.duration) && video.duration > 5) {
          if (video.ended || (!video.paused && video.currentTime >= video.duration - 0.6)) {
            userPaused = true;
            try { video.pause(); } catch (_) {}
            const endKey = vid || 'ended';
            if (sleepEndedNotifiedVid !== endKey) {
              sleepEndedNotifiedVid = endKey;
              try { if (window.VibeBridge && window.VibeBridge.onVideoEnded) window.VibeBridge.onVideoEnded(); } catch (_) {}
            }
          }
        }

        const isPlaying = !video.paused && !video.ended && video.readyState >= 2;
        if (isPlaying) lastPlayingAt = Date.now();
        const posMs = isFinite(video.currentTime) ? Math.max(0, Math.round(video.currentTime * 1000)) : 0;
        const durMs = (isFinite(video.duration) && video.duration > 0) ? Math.round(video.duration * 1000) : 0;

        if (durMs > 0 && (isPlaying || Math.abs(posMs - lastProgressPosMs) >= 400)) {
          lastProgressPosMs = posMs;
          const permille = Math.round((posMs / durMs) * 1000);
          try {
            if (window.VibeBridge && window.VibeBridge.onProgressUpdate) {
              window.VibeBridge.onProgressUpdate(permille, posMs, durMs);
            }
          } catch (_) {}
        }

        if (video.readyState >= 2 && vid && readySentId !== vid) {
          readySentId = vid;
          if (onWatch) ensureWatchLayoutClean();
          syncWebMediaSessionHandlers();
          try { if (window.VibeBridge && window.VibeBridge.onVideoReady) window.VibeBridge.onVideoReady(); } catch (_) {}
        }

        const title = document.title.replace(/\s*-\s*YouTube\s*$/i, '').trim() || 'VibeTube';
        const channel = onWatch ? getChannelName() : 'YouTube';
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
        lastProgressPosMs = -1;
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
      const v = getActiveVideo();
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
      const v = getActiveVideo();
      if (v) v.play().catch(() => {});
      setTimeout(lightweightTick, 120);
    },
    pause: () => {
      userPaused = true;
      pipResumeUntil = 0;
      const v = getActiveVideo();
      if (v) v.pause();
      setTimeout(lightweightTick, 120);
    },
    seekBy: (s) => {
      const v = getActiveVideo();
      const mp = document.getElementById('movie_player');
      const cur = (mp && typeof mp.getCurrentTime === 'function')
        ? mp.getCurrentTime()
        : (v && isFinite(v.currentTime) ? v.currentTime : NaN);
      if (isFinite(cur)) {
        smoothSeekTo(cur + s);
        setTimeout(lightweightTick, 120);
      }
    },
    seekTo: (sec) => {
      if (isFinite(sec)) {
        smoothSeekTo(sec);
        setTimeout(lightweightTick, 120);
      }
    },
    stopAndPark: () => {
      userPaused = true;
      pipResumeUntil = 0;
      try {
        const mp = document.getElementById('movie_player');
        if (mp && typeof mp.stopVideo === 'function') mp.stopVideo();
      } catch (_) {}
      try {
        const vids = document.querySelectorAll('video');
        for (let i = 0; i < vids.length; i++) {
          try { vids[i].pause(); } catch (_) {}
        }
      } catch (_) {}
    },
    navigateSpa: (relPath) => {
      try {
        if (!relPath || typeof relPath !== 'string') return false;
        const app = document.querySelector('ytm-app');
        if (!app) return false;
        const target = new URL(relPath, window.location.origin);
        const targetVid = target.pathname === '/watch' ? (target.searchParams.get('v') || '') : '';
        const curVid = getVideoId();
        userPaused = false;
        readySentId = '';

        // If the warm WebView is already parked on this exact videoId, resume/load directly in <200ms!
        if (targetVid && targetVid === curVid && window.location.pathname === '/watch') {
          const mp = document.getElementById('movie_player');
          if (mp && typeof mp.loadVideoById === 'function') {
            mp.loadVideoById(targetVid);
          } else {
            const v = getActiveVideo();
            if (v) {
              v.currentTime = 0;
              v.play().catch(() => {});
            }
          }
          syncRouteState();
          setTimeout(lightweightTick, 120);
          return true;
        }

        // Trigger YouTube's genuine in-page SPA router via synthetic <a> click inside ytm-app (4x faster than loadUrl!)
        const a = document.createElement('a');
        a.href = target.pathname + target.search;
        a.style.display = 'none';
        app.appendChild(a);
        a.click();
        a.remove();
        return true;
      } catch (_) {
        return false;
      }
    },
    closeWebOverlay: () => {
      try {
        const dismissTargets = document.querySelectorAll(
          '.ytWebScrimHiddenButton, ' +
          'c3-overlay.bottom-sheet-overlay, ' +
          'c3-overlay.bottom-sheet-overlay-scrim, ' +
          '.ytWebScrimHostBottomSheet, ' +
          '.ytWebScrimDialogContainer, ' +
          '.ytWebScrimHostModernOverlay, ' +
          'body > c3-overlay, ' +
          'bottom-sheet-container .close-button, ' +
          '.dialog-container button[aria-label*="Cancel"], ' +
          '.dialog-container button[aria-label*="Hủy"], ' +
          '.dialog-container button[aria-label*="Close"], ' +
          '.dialog-container button[aria-label*="Đóng"], ' +
          '.dialog-container button[aria-label*="OK"]'
        );
        for (let i = 0; i < dismissTargets.length; i++) {
          const el = dismissTargets[i];
          if (el && el.isConnected && !el.hidden) {
            const cs = getComputedStyle(el);
            if (cs.display !== 'none' && cs.visibility !== 'hidden') {
              el.click();
              setTimeout(syncWebOverlayState, 80);
              setTimeout(syncWebOverlayState, 240);
              return true;
            }
          }
        }
        document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
        setTimeout(syncWebOverlayState, 100);
        setTimeout(syncWebOverlayState, 260);
        return true;
      } catch (_) {}
      return false;
    },
    syncWebOverlayState: (force) => {
      syncWebOverlayState(!!force);
    },
    setLiveChatOpen: (open) => {
      liveChatOpenFlag = !!open;
      setHtmlClass('vibe-livechat-open', !!open);
    },
    setVideoQuality: (quality) => {
      try {
        const mp = document.getElementById('movie_player');
        if (!mp) return false;
        if (!quality || quality === 'auto' || quality === 'default') {
          manualQualityLocked = '';
          if (typeof mp.setPlaybackQualityRange === 'function') {
            try { mp.setPlaybackQualityRange('tiny', 'highres'); } catch (_) {}
          }
          if (typeof mp.setPlaybackQuality === 'function') mp.setPlaybackQuality('default');
        } else {
          manualQualityLocked = String(quality);
          if (typeof mp.setPlaybackQualityRange === 'function') {
            mp.setPlaybackQualityRange(manualQualityLocked, manualQualityLocked);
          }
          if (typeof mp.setPlaybackQuality === 'function') {
            mp.setPlaybackQuality(manualQualityLocked);
          }
        }
        return true;
      } catch (_) {
        return false;
      }
    },
    setPlaybackRate: (rate) => {
      try {
        const r = Number(rate);
        if (!isFinite(r) || r <= 0) return false;
        const mp = document.getElementById('movie_player');
        if (mp && typeof mp.setPlaybackRate === 'function') mp.setPlaybackRate(r);
        const v = getActiveVideo();
        if (v) v.playbackRate = r;
        return true;
      } catch (_) {
        return false;
      }
    },
    toggleLoop: () => {
      try {
        const v = getActiveVideo();
        if (!v) return false;
        v.loop = !v.loop;
        return v.loop;
      } catch (_) {
        return false;
      }
    },
    setCaptionTrack: (langCode, kind) => {
      try {
        const mp = document.getElementById('movie_player');
        if (!mp || typeof mp.setOption !== 'function') return false;
        if (!langCode) {
          mp.setOption('captions', 'track', {});
          if (typeof mp.unloadModule === 'function') {
            try { mp.unloadModule('captions'); } catch (_) {}
          }
        } else {
          if (typeof mp.loadModule === 'function') {
            try { mp.loadModule('captions'); } catch (_) {}
          }
          const track = { languageCode: String(langCode) };
          if (kind) track.kind = String(kind);
          mp.setOption('captions', 'track', track);
        }
        return true;
      } catch (_) {
        return false;
      }
    },
    closeEngagementPanel: () => {
      try {
        const btn = document.querySelector(
          'panel-container .engagement-panel-section-list-header button[aria-label*="Close"], ' +
          'panel-container .engagement-panel-section-list-header button[aria-label*="Đóng"], ' +
          'panel-container .engagement-panel-section-list-header button:last-of-type'
        );
        if (btn) {
          btn.click();
          setTimeout(syncEngagementPanelState, 120);
          return true;
        }
      } catch (_) {}
      return false;
    },
    setSleepTimerState: (endOfVideo, badgeText) => {
      sleepEndOfVideoArmed = !!endOfVideo;
      if (!sleepEndOfVideoArmed) sleepEndedNotifiedVid = '';
      try {
        const wt = document.getElementById('vibe-watch-timer');
        if (wt) {
          const lbl = wt.querySelector('.vwt-lbl');
          if (badgeText && typeof badgeText === 'string' && badgeText.length > 0) {
            wt.classList.add('active');
            if (lbl) lbl.textContent = badgeText;
          } else {
            wt.classList.remove('active');
            if (lbl) lbl.textContent = '';
          }
        }
      } catch (_) {}
    },
    setMiniMode: (on) => {
      setHtmlClass('vibe-mini-mode', !!on);
      if (on) {
        const v = getActiveVideo();
        if (v && !v.ended && v.paused && !userPaused) {
          v.play().catch(() => {});
        }
      }
    },
    setPipMode: (on) => {
      setHtmlClass('vibe-pip-mode', !!on);
      // Always clear in-app miniplayer mode when entering or leaving System PiP
      // so returning from PiP never leaves player controls & gestures hidden!
      setHtmlClass('vibe-mini-mode', false);
      if (on) {
        const v = getActiveVideo();
        const wasPlaying = v && (!v.paused || (Date.now() - lastPlayingAt) < 2000);
        if (wasPlaying && !userPaused) {
          pipResumeUntil = Date.now() + 2600;
          const keepAlive = () => {
            const cur = getActiveVideo();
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
    startSearchObserver();
    enhanceSearchSuggestions();
    bindGestures();
    startPanelObserver();
    syncEngagementPanelState();
    syncWebOverlayState();
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', onDomReady, { once: true });
  } else {
    onDomReady();
  }

  setInterval(lightweightTick, CFG.isBehindBrowse ? 2500 : 1000);
})();
        """.trimIndent()
    }
}
