package com.example.tv

/**
 * Single guarded JavaScript capture script covering:
 * - window.fetch & XMLHttpRequest.open/send hooks
 * - PerformanceObserver resource entries
 * - window.open override
 * - play event listener
 * - 900ms DOM scan (video, source, href, src, data-src, data-stream, data-playlist)
 * - JSON/text response walk (file, src, url, playlist, stream, link, quality keys 360/480/720, subtitles)
 * - Reports Referer, User-Agent, Origin, Cookie with every candidate URL.
 *
 * NOTE: androidx.webkit is not a project dependency (zero new dependencies rule), so this script
 * is injected at the earliest WebViewClient hooks (onPageStarted + onPageFinished) instead of
 * WebViewCompat.addDocumentStartJavaScript.
 */
object DocumentStartCaptureScript {
  const val PAUSE_AND_MUTE_ALL_MEDIA_JS: String =
    "(function(){try{document.querySelectorAll('video,audio').forEach(function(e){try{e.muted=true;e.pause();}catch(x){}});}catch(e){}})();"

  val SCRIPT: String = """
    (function(){
      if (window.__asserDocCaptureInstalled) return;
      window.__asserDocCaptureInstalled = true;

      var MEDIA_RE = /(\.m3u8|\.mp4|\.mpd|\.webm|playlist|manifest|\/hls\/)/i;
      var DOWNLOAD_RE = /(\/downloadz|up-4ever|up4ever|mediafire\.com|mega\.nz)/i;
      var reported = {};
      var seenQuals = {};

      function normalize(u) {
        if (!u || typeof u !== 'string') return '';
        var s = u.trim();
        if (s.indexOf('blob:') === 0 || s.indexOf('data:') === 0) return '';
        if (s.indexOf('//') === 0) s = 'https:' + s;
        if (s.indexOf('http') !== 0) return '';
        return s;
      }

      function reportCandidate(rawUrl) {
        try {
          var u = normalize(rawUrl);
          if (!u) return;
          if (!MEDIA_RE.test(u) || DOWNLOAD_RE.test(u)) return;
          if (reported[u]) return;
          reported[u] = true;
          var ua = (typeof navigator !== 'undefined' && navigator.userAgent) ? navigator.userAgent : '';
          var ref = (typeof document !== 'undefined' && document.referrer) ? document.referrer : (location.href || '');
          var orig = (typeof location !== 'undefined' && location.origin) ? location.origin : '';
          var ck = (typeof document !== 'undefined' && document.cookie) ? document.cookie : '';
          if (window.AndroidTvBridge && typeof window.AndroidTvBridge.onVideoDetectedWithHeaders === 'function') {
            window.AndroidTvBridge.onVideoDetectedWithHeaders(u, ua, ref, orig, ck);
          } else if (window.AndroidTvBridge && typeof window.AndroidTvBridge.onVideoDetected === 'function') {
            window.AndroidTvBridge.onVideoDetected(u);
          }
        } catch(e) {}
      }

      function reportQual(q) {
        try {
          var n = parseInt(q, 10);
          if (n === 360 || n === 480 || n === 720 || n === 1080) {
            if (!seenQuals[n]) {
              seenQuals[n] = true;
              var arr = Object.keys(seenQuals).join(',');
              if (window.AndroidTvBridge && typeof window.AndroidTvBridge.onQualitiesDetected === 'function') {
                window.AndroidTvBridge.onQualitiesDetected(arr);
              }
            }
          }
        } catch(e) {}
      }

      function walkObject(obj, depth) {
        if (!obj || depth > 5) return;
        if (typeof obj === 'string') {
          if (MEDIA_RE.test(obj)) reportCandidate(obj);
          return;
        }
        if (Array.isArray(obj)) {
          for (var i = 0; i < obj.length && i < 40; i++) walkObject(obj[i], depth + 1);
          return;
        }
        if (typeof obj === 'object') {
          var keys = Object.keys(obj);
          for (var j = 0; j < keys.length && j < 40; j++) {
            var k = keys[j];
            var kl = k.toLowerCase();
            var v = obj[k];
            if (kl === '360' || kl === '480' || kl === '720' || kl === '1080' ||
                kl === '360p' || kl === '480p' || kl === '720p' || kl === '1080p') {
              reportQual(kl);
            }
            if (kl === 'file' || kl === 'src' || kl === 'url' || kl === 'playlist' || kl === 'stream' || kl === 'link') {
              if (typeof v === 'string') reportCandidate(v);
              else walkObject(v, depth + 1);
            } else {
              walkObject(v, depth + 1);
            }
          }
        }
      }

      function inspectTextBody(text) {
        try {
          if (!text || text.length < 6 || text.length > 200000) return;
          var trimmed = text.trim();
          if (trimmed.charAt(0) === '{' || trimmed.charAt(0) === '[') {
            walkObject(JSON.parse(trimmed), 0);
          } else if (MEDIA_RE.test(trimmed)) {
            var matches = trimmed.match(/https?:\/\/[^\s"'<>\\]+/g);
            if (matches) {
              for (var i = 0; i < matches.length && i < 20; i++) reportCandidate(matches[i]);
            }
          }
        } catch(e) {}
      }

      // 1. Wrap window.fetch
      if (window.fetch) {
        var origFetch = window.fetch;
        window.fetch = function(input, init) {
          try {
            var reqUrl = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
            reportCandidate(reqUrl);
          } catch(e) {}
          var p = origFetch.apply(this, arguments);
          try {
            if (p && typeof p.then === 'function') {
              p.then(function(res) {
                try {
                  if (res && res.url) reportCandidate(res.url);
                  if (res && res.clone) {
                    var ct = (res.headers && res.headers.get && res.headers.get('content-type')) || '';
                    if (ct.indexOf('json') !== -1 || ct.indexOf('text') !== -1 || ct === '') {
                      res.clone().text().then(inspectTextBody).catch(function(){});
                    }
                  }
                } catch(e2) {}
              }).catch(function(){});
            }
          } catch(e3) {}
          return p;
        };
      }

      // 2. Wrap XMLHttpRequest open & send
      if (window.XMLHttpRequest) {
        var origOpen = XMLHttpRequest.prototype.open;
        var origSend = XMLHttpRequest.prototype.send;
        XMLHttpRequest.prototype.open = function(method, url) {
          try {
            this.__asserUrl = url;
            reportCandidate(url);
          } catch(e) {}
          return origOpen.apply(this, arguments);
        };
        XMLHttpRequest.prototype.send = function() {
          try {
            var xhr = this;
            xhr.addEventListener('load', function() {
              try {
                if (xhr.responseURL) reportCandidate(xhr.responseURL);
                if (xhr.responseText) inspectTextBody(xhr.responseText);
              } catch(e2) {}
            });
          } catch(e) {}
          return origSend.apply(this, arguments);
        };
      }

      // 3. PerformanceObserver for resource entries
      try {
        if (window.PerformanceObserver) {
          var po = new PerformanceObserver(function(list) {
            try {
              var entries = list.getEntries();
              for (var i = 0; i < entries.length; i++) reportCandidate(entries[i].name);
            } catch(e) {}
          });
          po.observe({ type: 'resource', buffered: true });
        }
      } catch(e) {}

      // 4. Override window.open
      try {
        var origWinOpen = window.open;
        window.open = function(u) {
          reportCandidate(u);
          return origWinOpen ? origWinOpen.apply(this, arguments) : null;
        };
      } catch(e) {}

      // 5. Listen for play events
      try {
        document.addEventListener('play', function(ev) {
          var t = ev && ev.target;
          if (t && (t.currentSrc || t.src)) reportCandidate(t.currentSrc || t.src);
        }, true);
      } catch(e) {}

      // 6. Scan DOM every 900ms
      function scanDom() {
        try {
          var nodes = document.querySelectorAll('video, source, [href], [src], [data-src], [data-stream], [data-playlist]');
          for (var i = 0; i < nodes.length && i < 200; i++) {
            var el = nodes[i];
            var attrs = ['currentSrc', 'src', 'href', 'data-src', 'data-stream', 'data-playlist'];
            for (var a = 0; a < attrs.length; a++) {
              var val = attrs[a] === 'currentSrc' ? el.currentSrc : (el.getAttribute ? el.getAttribute(attrs[a]) : '');
              if (val) reportCandidate(val);
            }
          }
        } catch(e) {}
      }
      setInterval(scanDom, 900);
      scanDom();
    })();
  """.trimIndent()
}
