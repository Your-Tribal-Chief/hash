package com.hash.browser.core

/**
 * YouTube serves its ads from its own servers, inside the same JSON that carries the video,
 * so host-based filter lists can't stop them. Like Brave and uBlock Origin, this script runs
 * before any YouTube code and strips the ad fields out of that JSON:
 *
 *  1. traps `ytInitialPlayerResponse` / `ytInitialData` (the data embedded in the first page)
 *  2. wraps JSON.parse, Response.json and fetch so later player/feed responses are cleaned too
 *  3. hides leftover ad slots in the feed and page with CSS
 *  4. fallback for ads stitched into the stream itself: while an ad plays it is muted,
 *     sped up to 16x, jumped to its end, and the Skip button is pressed
 *  5. removes the "ad blockers are not allowed" pop-up if it appears
 */
object YouTubeShield {

    val ORIGINS: Set<String> = setOf(
        "https://youtube.com",
        "https://*.youtube.com",
        "https://*.youtube-nocookie.com",
    )

    fun isYouTube(host: String?): Boolean {
        if (host == null) return false
        val h = host.lowercase()
        return h == "youtube.com" || h.endsWith(".youtube.com") || h.endsWith(".youtube-nocookie.com")
    }

    val SCRIPT = """
(function () {
  'use strict';
  if (window.__hashYT) return;
  window.__hashYT = 1;

  // ---------- 1. JSON pruning ----------
  var PLAYER_AD_KEYS = ['adPlacements', 'adSlots', 'playerAds', 'adBreakHeartbeatParams', 'adBreakParams'];
  var RENDERER_AD_KEYS = [
    'adSlotRenderer', 'displayAdRenderer', 'promotedSparklesWebRenderer', 'promotedSparklesTextSearchRenderer',
    'promotedVideoRenderer', 'compactPromotedVideoRenderer', 'searchPyvRenderer', 'bannerPromoRenderer',
    'statementBannerRenderer', 'brandVideoSingletonRenderer', 'brandVideoShelfRenderer', 'adActionInterstitialRenderer',
    'inFeedAdLayoutRenderer', 'companionAdRenderer', 'actionCompanionAdRenderer', 'imageCompanionAdRenderer',
    'mealbarPromoRenderer', 'primetimePromoRenderer', 'movingThumbnailRenderer_ad'
  ];

  function isAdItem(o) {
    if (!o || typeof o !== 'object') return false;
    for (var i = 0; i < RENDERER_AD_KEYS.length; i++) if (o[RENDERER_AD_KEYS[i]] !== undefined) return true;
    // rich grid items wrap the ad one level deeper
    var inner = o.richItemRenderer && o.richItemRenderer.content;
    if (inner) for (var j = 0; j < RENDERER_AD_KEYS.length; j++) if (inner[RENDERER_AD_KEYS[j]] !== undefined) return true;
    var sec = o.richSectionRenderer && o.richSectionRenderer.content;
    if (sec && (sec.statementBannerRenderer || sec.brandVideoShelfRenderer || sec.mealbarPromoRenderer)) return true;
    return false;
  }

  function pruneFeed(node, depth) {
    if (!node || typeof node !== 'object' || depth > 40) return;
    if (Array.isArray(node)) {
      for (var i = node.length - 1; i >= 0; i--) {
        if (isAdItem(node[i])) node.splice(i, 1);
        else pruneFeed(node[i], depth + 1);
      }
      return;
    }
    for (var k in node) {
      if (!Object.prototype.hasOwnProperty.call(node, k)) continue;
      var v = node[k];
      if (v && typeof v === 'object') pruneFeed(v, depth + 1);
    }
  }

  function prunePlayer(o) {
    if (!o || typeof o !== 'object') return;
    for (var i = 0; i < PLAYER_AD_KEYS.length; i++) {
      if (o[PLAYER_AD_KEYS[i]] !== undefined) delete o[PLAYER_AD_KEYS[i]];
    }
    try {
      var mr = o.auxiliaryUi && o.auxiliaryUi.messageRenderers;
      if (mr && mr.enforcementMessageViewModel) delete mr.enforcementMessageViewModel;
    } catch (e) {}
    try {
      if (o.playabilityStatus && o.playabilityStatus.errorScreen &&
          o.playabilityStatus.errorScreen.enforcementMessageViewModel) {
        delete o.playabilityStatus.errorScreen;
      }
    } catch (e) {}
    if (o.playerResponse) prunePlayer(o.playerResponse);
  }

  function clean(o) {
    if (!o || typeof o !== 'object') return o;
    try {
      if (Array.isArray(o)) {
        for (var i = 0; i < o.length; i++) clean(o[i]);
        return o;
      }
      if ('playerResponse' in o || 'adPlacements' in o || 'playerAds' in o || 'adSlots' in o || 'streamingData' in o) {
        prunePlayer(o);
      }
      if ('contents' in o || 'onResponseReceivedActions' in o || 'onResponseReceivedCommands' in o ||
          'onResponseReceivedEndpoints' in o || 'response' in o || 'items' in o) {
        pruneFeed(o, 0);
      }
    } catch (e) {}
    return o;
  }

  function trap(name) {
    var value;
    try {
      Object.defineProperty(window, name, {
        configurable: true,
        get: function () { return value; },
        set: function (v) { value = clean(v); }
      });
    } catch (e) {}
  }
  trap('ytInitialPlayerResponse');
  trap('ytInitialData');
  trap('playerResponse');

  var origParse = JSON.parse;
  JSON.parse = function () {
    var r = origParse.apply(this, arguments);
    return (r && typeof r === 'object') ? clean(r) : r;
  };
  try { Object.defineProperty(JSON.parse, 'toString', { value: function () { return origParse.toString(); } }); } catch (e) {}

  if (window.Response && Response.prototype.json) {
    var origJson = Response.prototype.json;
    Response.prototype.json = function () {
      return origJson.apply(this, arguments).then(clean);
    };
  }

  // ---------- 2. cosmetic hiding ----------
  var CSS = [
    'ytd-ad-slot-renderer', 'ytd-in-feed-ad-layout-renderer', 'ytd-banner-promo-renderer', 'ytd-statement-banner-renderer',
    'ytd-promoted-sparkles-web-renderer', 'ytd-promoted-video-renderer', 'ytd-display-ad-renderer', 'ytd-compact-promoted-video-renderer',
    'ytd-search-pyv-renderer', 'ytd-brand-video-singleton-renderer', 'ytd-brand-video-shelf-renderer', 'ytd-mealbar-promo-renderer',
    'ytd-primetime-promo-renderer', 'ytd-player-legacy-desktop-watch-ads-renderer', 'ytd-action-companion-ad-renderer',
    'ytd-companion-slot-renderer', 'ytd-engagement-panel-section-list-renderer[target-id="engagement-panel-ads"]',
    'ytd-rich-item-renderer:has(> #content > ytd-ad-slot-renderer)', 'ytd-rich-section-renderer:has(ytd-statement-banner-renderer)',
    '#masthead-ad', '#player-ads', '#panels > ytd-ads-engagement-panel-content-renderer', '.ytd-merch-shelf-renderer',
    'ad-slot-renderer', 'ytm-ad-slot-renderer', 'ytm-promoted-sparkles-web-renderer', 'ytm-promoted-video-renderer',
    'ytm-companion-ad-renderer', 'ytm-companion-slot', 'ytm-statement-banner-renderer', 'ytm-mealbar-promo-renderer',
    'ytm-rich-item-renderer:has(ad-slot-renderer)', 'ytm-rich-item-renderer:has(ytm-ad-slot-renderer)',
    'ytm-item-section-renderer:has(ytm-promoted-sparkles-web-renderer)', 'ytm-paid-content-overlay-renderer',
    '.ytp-ad-overlay-container', '.ytp-ad-overlay-slot', '.ytp-ad-image-overlay', '.ytp-featured-product',
    '.ytp-suggested-action-badge', 'ytd-enforcement-message-view-model', 'ytm-enforcement-message-view-model',
    'tp-yt-paper-dialog:has(ytd-enforcement-message-view-model)', '#offer-module'
  ].join(',') + '{display:none!important}';

  function addStyle() {
    var root = document.head || document.documentElement;
    if (!root) return false;
    if (document.getElementById('hash-yt-css')) return true;
    var s = document.createElement('style');
    s.id = 'hash-yt-css';
    s.textContent = CSS;
    root.appendChild(s);
    return true;
  }
  if (!addStyle()) document.addEventListener('DOMContentLoaded', addStyle);

  // ---------- 3. fallback skipper for stitched-in ads ----------
  var SKIP = '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, .ytp-ad-skip-button-slot button, ' +
             '.ytp-ad-overlay-close-button, ytm-skip-ad-button button, .ytm-skip-ad-button, button[class*="skip-ad"]';
  var muted = null, rate = null;

  function tick() {
    addStyle();
    var player = document.querySelector('#movie_player, .html5-video-player');
    var video = document.querySelector('#movie_player video, .html5-video-player video, video');
    var ad = !!(player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting')));

    if (ad && video) {
      if (muted === null) { muted = video.muted; rate = video.playbackRate || 1; }
      video.muted = true;
      try { video.playbackRate = 16; } catch (e) {}
      if (isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.25) {
        try { video.currentTime = video.duration - 0.1; } catch (e) {}
      }
      if (video.paused) { var p = video.play(); if (p && p.catch) p.catch(function () {}); }
    } else if (!ad && muted !== null && video) {
      video.muted = muted;
      try { video.playbackRate = rate; } catch (e) {}
      muted = null; rate = null;
    }

    var buttons = document.querySelectorAll(SKIP);
    for (var i = 0; i < buttons.length; i++) { try { buttons[i].click(); } catch (e) {} }

    // "Ad blockers are not allowed" pop-up
    var enf = document.querySelector('ytd-enforcement-message-view-model, ytm-enforcement-message-view-model');
    if (enf) {
      var dlg = enf.closest('tp-yt-paper-dialog, ytd-popup-container, bottom-sheet-container') || enf;
      dlg.remove();
      var bd = document.querySelector('tp-yt-iron-overlay-backdrop');
      if (bd) bd.remove();
      document.body && (document.body.style.overflow = '');
      if (video && video.paused) { var q = video.play(); if (q && q.catch) q.catch(function () {}); }
    }
  }
  setInterval(tick, 250);
})();
""".trimIndent()
}
