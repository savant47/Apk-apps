package com.example.sports

import java.net.URI

/**
 * Pure, zero-dependency ad-block, popup-lockdown, and external-redirect policy
 * for the hardened Sports WebView player (and editable ad-domain blocklist).
 *
 * Designed for total lockdown:
 * - Blocks ALL external links, popups, intents, market links, and file/APK downloads.
 * - Blocks ad networks, popunder brokers, redirect chains, and trackers via an editable domain list.
 * - Allows ONLY the current embed page's own host or legitimate media stream requests (m3u8/ts/mp4/key).
 */
object SportsAdBlockPolicy {

  val DEFAULT_AD_BLOCK_DOMAINS: List<String> = listOf(
    "doubleclick.net",
    "googlesyndication.com",
    "googleadservices.com",
    "googletagmanager.com",
    "google-analytics.com",
    "adservice.google.com",
    "popads.net",
    "popcash.net",
    "propellerads.com",
    "propu.sh",
    "adsterra.com",
    "adsterratools.com",
    "effectivegatecpm.com",
    "highperformanceformat.com",
    "profitablegatecpm.com",
    "topcreativeformat.com",
    "exoclick.com",
    "juicyads.com",
    "trafficjunky.net",
    "mgid.com",
    "taboola.com",
    "outbrain.com",
    "revcontent.com",
    "adskeeper.com",
    "adnxs.com",
    "criteo.com",
    "pubmatic.com",
    "rubiconproject.com",
    "openx.net",
    "bidswitch.net",
    "smartadserver.com",
    "onclickads.net",
    "onclickmax.com",
    "pushame.com",
    "notifpush.com",
    "monetag.com",
    "alwingulla.com",
    "in-page-push.com",
    "bet365.com",
    "1xbet.com",
    "melbet.com",
    "histats.com",
    "yandex.ru",
    "mc.yandex.ru",
    "clarity.ms",
    "facebook.net",
    "connect.facebook.net",
    "ads-twitter.com",
    "scorecardresearch.com",
    "quantserve.com",
    "acscdn.com",
    "adtng.com",
    "hilltopads.net",
    "clickadu.com",
    "admaven.com",
    "galaksion.com",
    "evadav.com",
    "richpush.co",
    "tsyndicate.com",
    "realsrv.com",
    "betterbanners.org"
  )

  private val blockedSchemes = setOf(
    "intent", "market", "tel", "mailto", "sms", "whatsapp", "tg", "fb", "twitter", "vnd", "blob"
  )

  private val blockedDownloadExtensions = listOf(
    ".apk", ".exe", ".msi", ".dmg", ".zip", ".rar", ".7z", ".pdf", ".doc", ".docx"
  )

  private val adPathHints = listOf(
    "/popunder", "/pop.js", "/ads.js", "/adserver", "/pagead/", "/doubleclick",
    "/click.php", "/redirect.php", "/go.php", "/banner", "/preroll", "/vast.xml",
    "popads", "propeller", "adsterra", "monetag"
  )

  private val mediaExtensions = listOf(
    ".m3u8", ".mpd", ".mp4", ".ts", ".m4s", ".m4a", ".aac", ".webm", ".vtt", ".key"
  )

  fun extractHost(url: String): String {
    val clean = url.trim()
    if (clean.isBlank()) return ""
    return try {
      (URI(clean).host ?: "").lowercase().removePrefix("www.")
    } catch (_: Exception) {
      clean.lowercase()
        .substringAfter("://", clean.lowercase())
        .substringBefore("/")
        .substringBefore("?")
        .substringBefore(":")
        .removePrefix("www.")
    }
  }

  fun normalizeDomainEntry(raw: String): String {
    val trimmed = raw.trim().lowercase()
    if (trimmed.isBlank()) return ""
    val host = if (trimmed.contains("://")) extractHost(trimmed) else trimmed
      .substringBefore("/")
      .substringBefore("?")
      .substringBefore(":")
      .removePrefix("www.")
      .trim('.')
    if (host.length < 3 || !host.contains('.')) return ""
    return host
  }

  fun isDirectMediaUrl(url: String): Boolean {
    val lower = url.trim().lowercase().substringBefore("#")
    val pathPart = lower.substringBefore("?")
    return mediaExtensions.any { pathPart.endsWith(it) } ||
      lower.contains(".m3u8?") ||
      lower.contains(".mp4?") ||
      lower.contains(".mpd?")
  }

  /**
   * Returns true if a sub-resource request should be blocked (returns empty WebResourceResponse).
   */
  fun isBlockedAdRequest(
    requestUrl: String,
    blocklistDomains: List<String>,
    adBlockEnabled: Boolean
  ): Boolean {
    if (!adBlockEnabled) return false
    val trimmed = requestUrl.trim()
    if (trimmed.isBlank()) return false
    val lower = trimmed.lowercase()

    // Never block actual video segments or manifests
    if (isDirectMediaUrl(lower)) return false

    val host = extractHost(lower)
    if (host.isNotBlank()) {
      for (domain in blocklistDomains) {
        val cleanDom = domain.trim().lowercase().removePrefix("www.")
        if (cleanDom.isBlank()) continue
        if (host == cleanDom || host.endsWith(".$cleanDom")) {
          return true
        }
      }
    }

    // Also block unmistakable ad-script paths
    if (adPathHints.any { lower.contains(it) }) {
      return true
    }

    return false
  }

  /**
   * Total lockdown navigation policy for `shouldOverrideUrlLoading`:
   * Returns true ONLY if navigation stays strictly within the embed's own domain (or a same-site
   * iframe host / explicit video CDN host) and is NOT an external link, ad domain, intent, or download.
   */
  fun isAllowedNavigationUrl(
    targetUrl: String,
    embedPageUrl: String,
    allowedHosts: Set<String> = emptySet(),
    blocklistDomains: List<String> = DEFAULT_AD_BLOCK_DOMAINS,
    adBlockEnabled: Boolean = true
  ): Boolean {
    val trimmed = targetUrl.trim()
    if (trimmed.isBlank()) return false
    if (trimmed.equals("about:blank", ignoreCase = true)) return true

    val lower = trimmed.lowercase()
    val scheme = lower.substringBefore(":", "")
    if (scheme in blockedSchemes) return false
    if (scheme != "http" && scheme != "https") return false

    // Block all executable/archive/APK download links
    val pathNoQuery = lower.substringBefore("?").substringBefore("#")
    if (blockedDownloadExtensions.any { pathNoQuery.endsWith(it) }) return false

    // Always deny known ad/tracker domains
    if (isBlockedAdRequest(lower, blocklistDomains, adBlockEnabled)) return false

    // Direct video manifest/media URLs are allowed
    if (isDirectMediaUrl(lower)) return true

    val targetHost = extractHost(lower)
    val embedHost = extractHost(embedPageUrl)
    if (targetHost.isBlank()) return false

    // Allow strictly same host or direct subdomain of the loaded embed page
    if (embedHost.isNotBlank() && isSameOrSubdomain(targetHost, embedHost)) {
      return true
    }

    // Allow explicitly allowlisted embed/player host captured during resolution
    if (allowedHosts.any { allowed ->
        val cleanAllowed = allowed.lowercase().removePrefix("www.")
        cleanAllowed.isNotBlank() && isSameOrSubdomain(targetHost, cleanAllowed)
      }) {
      return true
    }

    // Everything else is an external navigation/redirect -> STRICTLY BLOCKED
    return false
  }

  /**
   * Subframe (nested iframe) navigation policy for `shouldOverrideUrlLoading` when
   * `request.isForMainFrame == false`.
   * Sports embed pages (e.g. albaplayer / yallashot.team) legitimately load nested video player
   * iframes from separate streaming CDN hosts; this blocks ads, trackers, intents, and downloads
   * while allowing genuine cross-origin video iframes to load.
   */
  fun isAllowedSubframeUrl(
    targetUrl: String,
    blocklistDomains: List<String> = DEFAULT_AD_BLOCK_DOMAINS,
    adBlockEnabled: Boolean = true
  ): Boolean {
    val trimmed = targetUrl.trim()
    if (trimmed.isBlank()) return false
    if (trimmed.equals("about:blank", ignoreCase = true)) return true

    val lower = trimmed.lowercase()
    val scheme = lower.substringBefore(":", "")
    if (scheme in blockedSchemes) return false
    if (scheme != "http" && scheme != "https") return false

    val pathNoQuery = lower.substringBefore("?").substringBefore("#")
    if (blockedDownloadExtensions.any { pathNoQuery.endsWith(it) }) return false

    if (isBlockedAdRequest(lower, blocklistDomains, adBlockEnabled)) return false
    return true
  }

  private fun isSameOrSubdomain(host: String, base: String): Boolean {
    if (host == base) return true
    if (host.endsWith(".$base")) return true
    val hostRoot = rootRegistrableDomain(host)
    val baseRoot = rootRegistrableDomain(base)
    return hostRoot.isNotBlank() && hostRoot == baseRoot
  }

  private fun rootRegistrableDomain(host: String): String {
    val parts = host.split('.').filter { it.isNotBlank() }
    if (parts.size < 2) return host
    return "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
  }

  /**
   * Lightweight, Android 7 WebView-safe JS/CSS shield injected into sports embed pages:
   * - Permanently neutralizes window.open & target="_blank" external anchors.
   * - Hides ad banners, ad iframes, and transparent click-hijack overlays (huge z-index fixed layers).
   * - Keeps only the <video> / player container cleanly scaled full-bleed.
   */
  fun buildAntiAdShieldJs(adBlockEnabled: Boolean): String {
    val hideAdsSnippet = if (adBlockEnabled) {
      """
        var style = document.getElementById('asser-sports-ad-shield');
        if (!style) {
          style = document.createElement('style');
          style.id = 'asser-sports-ad-shield';
          style.textContent = [
            'ins.adsbygoogle, [class*="popunder"], .overlay-ad, .ad-overlay, .advertisement, [class*="e3lan-"], .albayalla-e3lan { display: none !important; visibility: hidden !important; pointer-events: none !important; width: 0 !important; height: 0 !important; }',
            'a[href*="1xbet"], a[href*="bet365"], a[href*="melbet"], a[href*="mostbet"] { pointer-events: none !important; display: none !important; }',
            'html, body { background: #000 !important; margin: 0 !important; padding: 0 !important; overflow: hidden !important; }'
          ].join('\n');
          (document.head || document.documentElement).appendChild(style);
        }
        if (typeof window.bpAdblocked === 'function') {
          window.bpAdblocked = function(cb) { if (typeof cb === 'function') { cb(false); } };
        }
        function isPlayerIframe(el) {
          var cls = (el.className ? String(el.className) : '').toLowerCase();
          var id = (el.id ? String(el.id) : '').toLowerCase();
          var name = (el.getAttribute('name') || '').toLowerCase();
          var allow = (el.getAttribute('allow') || '').toLowerCase();
          return el.hasAttribute('allowfullscreen') ||
            cls.indexOf('bp-') >= 0 || cls.indexOf('stream') >= 0 || cls.indexOf('media') >= 0 ||
            cls.indexOf('player') >= 0 || cls.indexOf('video') >= 0 || cls.indexOf('embed') >= 0 ||
            id.indexOf('player') >= 0 || id.indexOf('video') >= 0 || id.indexOf('stream') >= 0 ||
            name.indexOf('player') >= 0 || name.indexOf('search_iframe') >= 0 ||
            allow.indexOf('fullscreen') >= 0 || allow.indexOf('autoplay') >= 0;
        }
        function purgeOverlays() {
          try {
            var all = document.querySelectorAll('div, a, span, section, iframe');
            for (var i = 0; i < all.length; i++) {
              var el = all[i];
              if (!el || el.tagName === 'VIDEO') continue;
              if (el.querySelector && el.querySelector('video')) continue;
              if (el.tagName === 'A') {
                el.removeAttribute('target');
                var href = (el.getAttribute('href') || '').toLowerCase();
                var isAdLink = href.indexOf('1xbet') >= 0 || href.indexOf('bet365') >= 0 || href.indexOf('melbet') >= 0 || href.indexOf('doubleclick') >= 0;
                if (isAdLink) {
                  el.style.display = 'none';
                  el.style.pointerEvents = 'none';
                  el.onclick = function(e){ if(e){e.preventDefault(); e.stopPropagation();} return false; };
                }
              }
              if (el.tagName === 'IFRAME') {
                if (isPlayerIframe(el)) continue;
                var src = (el.getAttribute('src') || '').toLowerCase();
                var isExplicitAdIframe = src.length > 0 && (
                  src.indexOf('doubleclick') >= 0 || src.indexOf('googlesyndication') >= 0 ||
                  src.indexOf('popads') >= 0 || src.indexOf('propeller') >= 0 ||
                  src.indexOf('adsterra') >= 0 || src.indexOf('mgid') >= 0 ||
                  src.indexOf('taboola') >= 0 || src.indexOf('1xbet') >= 0 ||
                  src.indexOf('bet365') >= 0 || src.indexOf('melbet') >= 0 ||
                  src.indexOf('/ads/') >= 0 || src.indexOf('/banner') >= 0
                );
                if (isExplicitAdIframe) {
                  el.remove();
                  continue;
                }
                continue;
              }
              var cs = window.getComputedStyle(el);
              if (cs && (cs.position === 'fixed' || cs.position === 'absolute')) {
                var z = parseInt(cs.zIndex || '0', 10);
                var op = parseFloat(cs.opacity || '1');
                var bg = cs.backgroundColor || '';
                var isTransparentCover = (op < 0.15 || bg === 'rgba(0, 0, 0, 0)' || bg === 'transparent');
                if ((z >= 999 || (isTransparentCover && z >= 10)) && el.offsetWidth > 120 && el.offsetHeight > 120) {
                  var cls = (el.className ? String(el.className) : '').toLowerCase();
                  var id = (el.id ? String(el.id) : '').toLowerCase();
                  var hasControls = cls.indexOf('vjs') >= 0 || cls.indexOf('jw-') >= 0 || cls.indexOf('plyr') >= 0 ||
                    cls.indexOf('clappr') >= 0 || cls.indexOf('aplr') >= 0 || cls.indexOf('bp-') >= 0 ||
                    cls.indexOf('art-') >= 0 || cls.indexOf('dplayer') >= 0 || cls.indexOf('fluid_') >= 0 ||
                    cls.indexOf('player') >= 0 || cls.indexOf('video') >= 0 || cls.indexOf('play') >= 0 ||
                    id.indexOf('bp-') >= 0 || id.indexOf('player') >= 0 || id.indexOf('video') >= 0 || id.indexOf('play') >= 0;
                  if (!hasControls) {
                    el.style.display = 'none';
                    el.style.pointerEvents = 'none';
                  }
                }
              }
            }
          } catch (e) {}
        }
        purgeOverlays();
        if (!window.__asserSportsPurgeTimer) {
          window.__asserSportsPurgeTimer = setInterval(purgeOverlays, 1800);
        }
      """.trimIndent()
    } else ""

    return """
      (function() {
        try {
          window.open = function() { return null; };
          window.alert = function() {};
          window.confirm = function() { return false; };
          window.prompt = function() { return null; };
          $hideAdsSnippet
          var vids = document.querySelectorAll('video');
          for (var j = 0; j < vids.length; j++) {
            try {
              vids[j].setAttribute('playsinline', 'true');
              vids[j].setAttribute('webkit-playsinline', 'true');
              if (vids[j].paused) {
                var p = vids[j].play();
                if (p && p.catch) p.catch(function(){});
              }
            } catch(e) {}
          }
        } catch(e) {}
      })();
    """.trimIndent()
  }

  /**
   * Safe JS helpers routed from our native Compose overlay buttons directly to the HTML5 <video>
   * so users can play/pause/mute/seek WITHOUT ever clicking hijacked page layers.
   */
  fun buildToggleVideoPlayPauseJs(): String = """
    (function(){
      try {
        function findVideo(doc) {
          if (!doc) return null;
          var v = doc.querySelector('video');
          if (v) return v;
          var frames = doc.querySelectorAll('iframe');
          for (var i = 0; i < frames.length; i++) {
            try {
              var inner = findVideo(frames[i].contentDocument);
              if (inner) return inner;
            } catch(e) {}
          }
          return null;
        }
        var v = findVideo(document);
        if (v) {
          if (v.paused) { v.muted = false; var p = v.play(); if(p && p.catch) p.catch(function(){}); return 'playing'; }
          else { v.pause(); return 'paused'; }
        }
        var bpGate = document.getElementById('bp-gate');
        if (bpGate && bpGate.offsetParent !== null) {
          bpGate.click();
          return 'clicked_bp_gate';
        }
        var btn = document.querySelector('.vjs-big-play-button, .jw-icon-playback, .plyr__control--overlaid, button[aria-label*="Play"], button[title*="Play"], .play-btn, .btn-play, #play, #play-button, .play-button, .aplr-player-btn, [class*="play"], [id*="play"]');
        if (btn) { btn.click(); return 'clicked_play'; }
      } catch(e) {}
      return 'none';
    })();
  """.trimIndent()

  fun buildToggleMuteJs(): String = """
    (function(){
      try {
        var v = document.querySelector('video');
        if (v) { v.muted = !v.muted; return v.muted ? 'muted' : 'unmuted'; }
      } catch(e) {}
      return 'none';
    })();
  """.trimIndent()

  fun buildSeekRelativeJs(deltaSeconds: Int): String = """
    (function(){
      try {
        var v = document.querySelector('video');
        if (v && isFinite(v.currentTime)) {
          var next = Math.max(0, v.currentTime + ($deltaSeconds));
          if (isFinite(v.duration) && v.duration > 0) { next = Math.min(v.duration, next); }
          v.currentTime = next;
          return 'ok';
        }
      } catch(e) {}
      return 'none';
    })();
  """.trimIndent()
}
