package com.example.sports

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.SslError
import android.os.Build
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.AppDiagnosticsLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

data class YacineDomScrapeResult(
  val cardsJson: String,
  val pageTitle: String,
  val bodySnippet: String,
  val durationMs: Long
)

/**
 * Hidden, self-destroying WebView DOM scraper for experimental Yacine (https://yacinews.com/).
 *
 * Yacine's backend API is encrypted and decrypted exclusively by the page's own JavaScript.
 * This scraper loads the page in a hidden off-screen WebView with JS enabled, polls the rendered
 * DOM up to 12 seconds for match cards, extracts them via evaluateJavascript, and IMMEDIATELY
 * destroys the WebView in a finally block so 1 GB RAM Android 7 devices never leak memory.
 */
object YacineHiddenWebViewScraper {

  private const val MAX_POLL_DURATION_MS = 12_000L
  private const val POLL_INTERVAL_MS = 600L

  @SuppressLint("SetJavaScriptEnabled")
  suspend fun scrapeRenderedDom(
    context: Context,
    url: String
  ): YacineDomScrapeResult = withContext(Dispatchers.Main) {
    val startedAt = System.currentTimeMillis()
    var webView: WebView? = null
    var rendererGone = false
    try {
      var pageFinished = false
      webView = WebView(context.applicationContext).apply {
        setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          try {
            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
          } catch (_: Throwable) {}
        }
        try {
          val wSpec = android.view.View.MeasureSpec.makeMeasureSpec(1280, android.view.View.MeasureSpec.EXACTLY)
          val hSpec = android.view.View.MeasureSpec.makeMeasureSpec(720, android.view.View.MeasureSpec.EXACTLY)
          measure(wSpec, hSpec)
          layout(0, 0, 1280, 720)
        } catch (_: Throwable) {}
        settings.apply {
          javaScriptEnabled = true
          domStorageEnabled = true
          cacheMode = WebSettings.LOAD_NO_CACHE
          setSupportMultipleWindows(false)
          javaScriptCanOpenWindowsAutomatically = false
          allowFileAccess = false
          allowContentAccess = false
          loadsImagesAutomatically = false
          blockNetworkImage = true
          userAgentString = SportsHtmlToolkit.DESKTOP_USER_AGENT
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
          }
        }
        webChromeClient = object : WebChromeClient() {
          override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: android.os.Message?
          ): Boolean = false
        }
        webViewClient = object : WebViewClient() {
          override fun shouldInterceptRequest(
            view: WebView?,
            request: WebResourceRequest?
          ): WebResourceResponse? {
            val reqUrl = request?.url?.toString().orEmpty()
            if (SportsAdBlockPolicy.isBlockedAdRequest(reqUrl, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true)) {
              return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            return super.shouldInterceptRequest(view, request)
          }

          override fun onPageFinished(view: WebView?, loadedUrl: String?) {
            pageFinished = true
          }

          override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
            handler?.proceed()
          }

          override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            rendererGone = true
            pageFinished = true
            AppDiagnosticsLogger.log(
              tag = "Matches",
              message = "Yacine hidden WebView renderer process gone (OOM/crash) — handled safely without crashing app",
              isError = true
            )
            try {
              view?.webChromeClient = null
              view?.webViewClient = com.example.tv.SafeTeardownWebViewClient
              view?.removeAllViews()
              view?.destroy()
            } catch (_: Throwable) {
            }
            if (webView === view) {
              webView = null
            }
            // Return true so Chromium/Android does NOT terminate the host app process
            return true
          }
        }
        loadUrl(url)
      }

      var lastTitle = ""
      var lastBody = ""
      var cardsJson = "[]"
      val deadline = startedAt + MAX_POLL_DURATION_MS

      while (System.currentTimeMillis() < deadline && !rendererGone) {
        delay(POLL_INTERVAL_MS)
        if (rendererGone) break
        if (!pageFinished && System.currentTimeMillis() - startedAt < 2_400L) {
          continue
        }
        val activeWv = webView ?: break
        val rawEval = evaluateJsSafe(activeWv, DOM_EXTRACT_JS)
        val parsed = decodeJsJsonObject(rawEval)
        if (parsed != null) {
          lastTitle = parsed.optString("title", "")
          lastBody = parsed.optString("body", "")
          val arr = parsed.optJSONArray("cards")
          if (arr != null && arr.length() > 0) {
            cardsJson = arr.toString()
            break
          }
        }
      }

      val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
      YacineDomScrapeResult(
        cardsJson = cardsJson,
        pageTitle = lastTitle,
        bodySnippet = lastBody.take(200),
        durationMs = elapsed
      )
    } catch (ce: CancellationException) {
      throw ce
    } finally {
      val wv = webView
      webView = null
      if (wv != null) {
        try {
          wv.webChromeClient = null
          wv.webViewClient = com.example.tv.SafeTeardownWebViewClient
          wv.stopLoading()
          wv.onPause()
          wv.removeAllViews()
          wv.post {
            try {
              wv.destroy()
            } catch (_: Throwable) {
            }
          }
        } catch (_: Throwable) {
        }
      }
    }
  }

  private suspend fun evaluateJsSafe(webView: WebView, script: String): String {
    return withTimeoutOrNull(2_000L) {
      suspendCancellableCoroutine { cont ->
        try {
          webView.evaluateJavascript(script) { value ->
            if (cont.isActive) cont.resume(value ?: "")
          }
        } catch (_: Throwable) {
          if (cont.isActive) cont.resume("")
        }
      }
    }.orEmpty()
  }

  private fun decodeJsJsonObject(rawEval: String): JSONObject? {
    val trimmed = rawEval.trim()
    if (trimmed.isBlank() || trimmed == "null") return null
    return try {
      // evaluateJavascript wraps JSON strings in quotes with escaped characters
      val unquoted = if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
        org.json.JSONTokener(trimmed).nextValue()?.toString().orEmpty()
      } else {
        trimmed
      }
      if (unquoted.startsWith("{")) JSONObject(unquoted) else null
    } catch (_: Throwable) {
      null
    }
  }

  private val DOM_EXTRACT_JS = """
    (function() {
      try {
        var title = (document.title || '').trim();
        var bodyText = (document.body ? (document.body.innerText || document.body.textContent || '') : '')
          .replace(/\s+/g, ' ').trim().slice(0, 220);

        var selectors = [
          '.match-card', '.match-item', '.match-container', '.AY_Match',
          '[class*="match-card"]', '[class*="match_card"]', '[class*="match-box"]',
          '[class*="event-card"]', '[data-match-id]', 'article[class*="match"]'
        ];
        var nodes = [];
        for (var s = 0; s < selectors.length; s++) {
          var found = document.querySelectorAll(selectors[s]);
          if (found && found.length > 0) { nodes = Array.prototype.slice.call(found); break; }
        }
        if (nodes.length === 0) {
          var links = document.querySelectorAll('a[href]');
          for (var i = 0; i < links.length; i++) {
            var a = links[i];
            if (a.querySelectorAll('img').length >= 2 && (a.innerText || '').trim().length >= 5) {
              nodes.push(a);
            }
          }
        }

        var cards = [];
        var seen = {};
        for (var j = 0; j < nodes.length && cards.length < 80; j++) {
          var el = nodes[j];
          var nameEls = el.querySelectorAll('.team-name, .TM_Name, [class*="team-name"], [class*="teamName"], h3, h4, span');
          var imgs = el.querySelectorAll('img');
          var home = '', away = '', homeLogo = '', awayLogo = '';

          if (imgs.length >= 2) {
            homeLogo = imgs[0].getAttribute('data-src') || imgs[0].getAttribute('src') || '';
            awayLogo = imgs[1].getAttribute('data-src') || imgs[1].getAttribute('src') || '';
            home = (imgs[0].getAttribute('alt') || '').trim();
            away = (imgs[1].getAttribute('alt') || '').trim();
          }

          var teamNameCandidates = [];
          for (var k = 0; k < nameEls.length; k++) {
            var cls = (nameEls[k].className || '').toString().toLowerCase();
            var txt = (nameEls[k].innerText || '').trim();
            if (!txt || txt.length < 2 || txt.length > 45) continue;
            if (/^\d+\s*[-:]\s*\d+$/.test(txt) || /^\d{1,2}:\d{2}/.test(txt)) continue;
            if (cls.indexOf('team') >= 0 || cls.indexOf('name') >= 0 || nameEls[k].tagName === 'H3' || nameEls[k].tagName === 'H4') {
              if (teamNameCandidates.indexOf(txt) < 0) teamNameCandidates.push(txt);
            }
          }
          if (teamNameCandidates.length >= 2) {
            home = teamNameCandidates[0];
            away = teamNameCandidates[1];
          }
          if (!home || !away || home === away) continue;

          var anchor = el.tagName === 'A' ? el : el.querySelector('a[href]');
          var watchUrl = anchor ? (anchor.href || anchor.getAttribute('href') || '') : '';
          var timeEl = el.querySelector('[class*="time"], time, .MT_Time');
          var statusEl = el.querySelector('[class*="status"], [class*="stat"], [class*="state"], [class*="live"]');
          var scoreEl = el.querySelector('[class*="score"], [class*="result"], .MT_Result');
          var leagueEl = el.querySelector('[class*="league"], [class*="comp"], [class*="cup"], [class*="tour"]');

          var timeText = timeEl ? (timeEl.innerText || '').trim() : '';
          var statusText = statusEl ? (statusEl.innerText || '').trim() : '';
          var scoreText = scoreEl ? (scoreEl.innerText || '').trim() : '';
          var leagueName = leagueEl ? (leagueEl.innerText || '').trim() : '';

          var key = home + '|' + away + '|' + watchUrl;
          if (seen[key]) continue;
          seen[key] = true;

          cards.push({
            homeTeam: home,
            awayTeam: away,
            homeLogo: homeLogo,
            awayLogo: awayLogo,
            timeText: timeText,
            statusText: statusText,
            scoreText: scoreText,
            leagueName: leagueName,
            watchUrl: watchUrl
          });
        }
        return JSON.stringify({ title: title, body: bodyText, cards: cards });
      } catch (e) {
        return JSON.stringify({ title: '', body: String(e), cards: [] });
      }
    })();
  """.trimIndent()
}
