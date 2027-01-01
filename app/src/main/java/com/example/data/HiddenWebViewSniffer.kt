package com.example.data

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Shared JS snippets, URL matcher, Cloudflare detector, and Range validator
 * for the last-resort hidden WebView media sniffer.
 */
object HiddenWebViewSniffer {
  const val JS_BRIDGE_NAME = "__asserMedia"
  const val POLL_INTERVAL_MS = 500L
  const val FAILOVER_FAST_CAP_MS = 8_000L
  const val HARD_CAP_MS = 20_000L

  fun computeCaptureWaitMs(remainingServers: Int): Long {
    return if (remainingServers > 0) FAILOVER_FAST_CAP_MS else HARD_CAP_MS
  }

  private val mediaMarkers = listOf(
    ".m3u8", ".mp4", ".mpd", "manifest", "playlist", "/hls/", "master"
  )

  private const val MAX_PROBE_BYTES = 64 * 1024

  private val validationClient: OkHttpClient by lazy {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .connectTimeout(5, TimeUnit.SECONDS)
      .readTimeout(5, TimeUnit.SECONDS)
      .callTimeout(8, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  fun isCandidateMediaUrl(rawUrl: String): Boolean {
    val clean = rawUrl.trim()
    if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
      return false
    }
    val lower = clean.lowercase()
    return mediaMarkers.any { lower.contains(it) }
  }

  fun isCloudflarePage(title: String?, bodySnippet: String?): Boolean {
    val t = title.orEmpty()
    if (t.contains("Just a moment", ignoreCase = true)) return true
    val b = bodySnippet.orEmpty().lowercase()
    return b.contains("cf-challenge") || b.contains("checking your browser")
  }

  /**
   * Validates a sniffed media URL with GET Range: bytes=0-1024.
   * Accepts #EXTM3U, video MIME types, mpegurl, dash+xml, and also application/octet-stream /
   * application/binary (or any 200/206 with > 0 bytes) when path ends in .mp4, .m4v, or .m3u8.
   */
  fun validateSniffedUrl(url: String, referer: String, userAgent: String): Boolean {
    if (!isCandidateMediaUrl(url)) return false
    val pathOnly = url.trim().lowercase().substringBefore('?').substringBefore('#')
    val isKnownMediaExt = pathOnly.endsWith(".mp4") || pathOnly.endsWith(".m4v") || pathOnly.endsWith(".m3u8")
    return try {
      val req = Request.Builder()
        .url(url.trim())
        .get()
        .header("Range", "bytes=0-1024")
        .header("Accept-Encoding", "identity")
        .apply {
          if (referer.isNotBlank()) header("Referer", referer.trim())
          if (userAgent.isNotBlank()) header("User-Agent", userAgent.trim())
        }
        .build()
      validationClient.newCall(req).execute().use { resp ->
        if (resp.code != 200 && resp.code != 206) return false
        val ct = resp.header("Content-Type").orEmpty().lowercase()
        val buf = ByteArray(MAX_PROBE_BYTES)
        var bytesRead = 0
        resp.body?.byteStream()?.use { input ->
          while (bytesRead < MAX_PROBE_BYTES) {
            val n = input.read(buf, bytesRead, MAX_PROBE_BYTES - bytesRead)
            if (n <= 0) break
            bytesRead += n
          }
        }
        val prefixLen = minOf(bytesRead, 16)
        val prefix = if (prefixLen > 0) String(buf, 0, prefixLen, Charsets.UTF_8).trimStart() else ""
        val isOctetStream = ct.contains("application/octet-stream") || ct.contains("application/binary")
        prefix.startsWith("#EXTM3U") ||
          ct.startsWith("video/") ||
          ct.contains("mpegurl") ||
          ct.contains("dash+xml") ||
          (isKnownMediaExt && isOctetStream) ||
          (isKnownMediaExt && bytesRead > 0)
      }
    } catch (_: java.io.InterruptedIOException) {
      if (isKnownMediaExt) {
        AppDiagnosticsLogger.log(
          "EXTRACT",
          "[EXTRACT] validate=inconclusive url=${DirectHttpExtractors.hostAndPath(url)}"
        )
        true
      } else {
        false
      }
    } catch (_: Throwable) {
      false
    }
  }

  /**
   * JS hook injected into every frame on onPageStarted and onPageFinished.
   * Patches window.fetch, XMLHttpRequest.prototype.open, URL.createObjectURL, and HTMLMediaElement.src.
   */
  val HOOK_SCRIPT: String = """
    (function(){
      try {
        if (window.__asserSnifferInstalled) return;
        window.__asserSnifferInstalled = true;
        var markers = ['.m3u8','.mp4','.mpd','manifest','playlist','/hls/','master'];
        function check(u){
          try {
            if (!u || typeof u !== 'string') return;
            var l = u.toLowerCase();
            if (l.indexOf('http') !== 0) return;
            for (var i = 0; i < markers.length; i++) {
              if (l.indexOf(markers[i]) !== -1) {
                if (window.$JS_BRIDGE_NAME && window.$JS_BRIDGE_NAME.onMedia) {
                  window.$JS_BRIDGE_NAME.onMedia(u);
                }
                return;
              }
            }
          } catch(e){}
        }
        var origFetch = window.fetch;
        if (origFetch) {
          window.fetch = function(input){
            try { check(typeof input === 'string' ? input : (input && input.url)); } catch(e){}
            return origFetch.apply(this, arguments);
          };
        }
        var origOpen = XMLHttpRequest.prototype.open;
        if (origOpen) {
          XMLHttpRequest.prototype.open = function(m, u){
            try { check(u); } catch(e){}
            return origOpen.apply(this, arguments);
          };
        }
        var origCreateObj = URL.createObjectURL;
        if (origCreateObj) {
          URL.createObjectURL = function(obj){
            try { if (obj && obj.url) check(obj.url); } catch(e){}
            return origCreateObj.apply(this, arguments);
          };
        }
        var desc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
        if (desc && desc.set) {
          Object.defineProperty(HTMLMediaElement.prototype, 'src', {
            configurable: true,
            get: function(){ return desc.get ? desc.get.call(this) : ''; },
            set: function(v){
              try { check(v); } catch(e){}
              return desc.set.call(this, v);
            }
          });
        }
      } catch(e){}
    })();
  """.trimIndent()

  /**
   * Mutes first <video>, calls play(), and clicks the first play control overlay.
   */
  val AUTO_PLAY_CLICK_SCRIPT: String = """
    (function(){
      try {
        var v = document.querySelector('video');
        if (v) {
          try { v.muted = true; } catch(e){}
          try { var p = v.play(); if (p && p.catch) p.catch(function(){}); } catch(e){}
        }
        var selectors = ['video','[class*=play]','[id*=play]','.play-button','.vjs-big-play-button','[class*=overlay]'];
        for (var i = 0; i < selectors.length; i++) {
          var el = document.querySelector(selectors[i]);
          if (el) {
            try { el.click(); return; } catch(e){}
          }
        }
        if (document.body) { try { document.body.click(); } catch(e){} }
      } catch(e){}
    })();
  """.trimIndent()
}
