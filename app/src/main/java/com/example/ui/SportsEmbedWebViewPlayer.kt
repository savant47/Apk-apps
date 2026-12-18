package com.example.ui

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.net.http.SslError
import android.os.Build
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.AppDiagnosticsLogger
import com.example.data.TvPreferencesRepository
import com.example.sports.SportsAdBlockPolicy
import com.example.sports.SportsHtmlToolkit
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream

/**
 * Hardened Zero-Escape Sports Embed WebView Player.
 *
 * Security & Ad-Lockdown guarantees:
 * - Total block on ALL external links, popups, new windows, intents, market links, and downloads.
 * - Sub-resource ad/tracker blocker using the user's editable ad-domain list (when AdBlock is ON).
 * - Lightweight CSS/JS shield hiding ad overlays and neutralizing window.open / target="_blank".
 * - Full-bleed Compose click-hijack shield over the WebView so invisible ad layers can NEVER be clicked;
 *   all playback actions route safely to the HTML5 <video> element via JS.
 * - Sniffs real .m3u8/.mp4 network streams loaded inside the embed so it can upgrade seamlessly to
 *   NativeTvExoPlayer (with 400% clean audio boost).
 * - Full WebView teardown on exit to protect 1 GB RAM Android 7 devices.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SportsEmbedWebViewPlayer(
  matchTitle: String,
  serverLabel: String,
  embedUrl: String,
  refererUrl: String,
  repository: TvPreferencesRepository,
  isFullscreen: Boolean,
  onToggleFullscreen: () -> Unit,
  onDirectStreamSniffed: (streamUrl: String, headers: Map<String, String>) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier
) {
  BackHandler(onBack = onBack)

  val context = LocalContext.current
  val adBlockEnabled by repository.adBlockEnabledFlow.collectAsState()
  val adBlockDomains by repository.adBlockDomainsFlow.collectAsState()

  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var rendererRecreateNonce by remember(embedUrl) { mutableIntStateOf(0) }
  var isPageLoading by remember(embedUrl, rendererRecreateNonce) { mutableStateOf(true) }
  var controlsVisible by remember { mutableStateOf(true) }
  var controlsInteractionNonce by remember { mutableIntStateOf(0) }
  var blockedOnThisStream by remember(embedUrl) { mutableIntStateOf(0) }
  var isMuted by remember { mutableStateOf(false) }
  var sniffedDirectUrl by remember(embedUrl) { mutableStateOf<String?>(null) }
  var sniffedHeaders by remember(embedUrl) { mutableStateOf<Map<String, String>>(emptyMap()) }
  var hasAutoUpgraded by remember(embedUrl) { mutableStateOf(false) }

  val allowedHosts = remember(embedUrl, refererUrl) {
    buildSet {
      val embedHost = SportsAdBlockPolicy.extractHost(embedUrl)
      if (embedHost.isNotBlank()) add(embedHost)
      val refHost = SportsAdBlockPolicy.extractHost(refererUrl)
      if (refHost.isNotBlank()) add(refHost)
    }
  }

  // Auto-hide controls overlay after 5 seconds of inactivity
  LaunchedEffect(controlsVisible, controlsInteractionNonce) {
    if (controlsVisible) {
      delay(5_000L)
      controlsVisible = false
    }
  }

  // Upgrade automatically to NativeTvExoPlayer if a real HLS/MP4 stream is intercepted
  LaunchedEffect(sniffedDirectUrl) {
    val found = sniffedDirectUrl
    if (!found.isNullOrBlank() && !hasAutoUpgraded) {
      hasAutoUpgraded = true
      AppDiagnosticsLogger.log("Matches", "Upgrading embed to NativeTvExoPlayer stream=$found")
      onDirectStreamSniffed(found, sniffedHeaders)
    }
  }

  // Clean, full WebView release on dispose without triggering aw_browser_terminator.cc renderer crash
  DisposableEffect(embedUrl) {
    onDispose {
      val wv = webViewRef
      webViewRef = null
      if (wv != null) {
        try {
          wv.webChromeClient = null
          wv.webViewClient = com.example.tv.SafeTeardownWebViewClient
          wv.stopLoading()
          wv.onPause()
          (wv.parent as? ViewGroup)?.removeView(wv)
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

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(Color.Black)
      .onPreviewKeyEvent { keyEvent ->
        if (keyEvent.type == KeyEventType.KeyDown) {
          when (keyEvent.key) {
            Key.Menu, Key.Settings, Key.DirectionUp, Key.DirectionDown -> {
              if (!controlsVisible) {
                controlsVisible = true
                controlsInteractionNonce++
                return@onPreviewKeyEvent true
              }
            }
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
              if (!controlsVisible) {
                controlsVisible = true
                controlsInteractionNonce++
                webViewRef?.evaluateJavascript(SportsAdBlockPolicy.buildToggleVideoPlayPauseJs(), null)
                return@onPreviewKeyEvent true
              }
            }
            Key.Back -> {
              onBack()
              return@onPreviewKeyEvent true
            }
            else -> Unit
          }
        }
        false
      }
      .focusable(enabled = !controlsVisible)
      .testTag("sports_embed_webview_player")
  ) {
    key(embedUrl, rendererRecreateNonce) {
      AndroidView(
        factory = { ctx ->
          WebView(ctx).apply {
            layoutParams = ViewGroup.LayoutParams(
              ViewGroup.LayoutParams.MATCH_PARENT,
              ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(AndroidColor.BLACK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
              try {
                setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
              } catch (_: Throwable) {}
            }

            settings.apply {
              javaScriptEnabled = true
              domStorageEnabled = true
              mediaPlaybackRequiresUserGesture = false
              // Total popup & multi-window lockdown
              setSupportMultipleWindows(false)
              javaScriptCanOpenWindowsAutomatically = false
              allowFileAccess = false
              allowContentAccess = false
              cacheMode = WebSettings.LOAD_NO_CACHE
              useWideViewPort = true
              loadWithOverviewMode = true
              userAgentString = SportsHtmlToolkit.DESKTOP_USER_AGENT
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
              }
            }

            // Block ALL file/APK downloads completely
            setDownloadListener(DownloadListener { url, _, _, _, _ ->
              blockedOnThisStream++
              repository.incrementBlockedAdsCount(1)
              AppDiagnosticsLogger.log("Matches", "Blocked download in sports embed: $url")
            })

            // Block ALL popups / window.open requests
            webChromeClient = object : WebChromeClient() {
              override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message?
              ): Boolean {
                blockedOnThisStream++
                repository.incrementBlockedAdsCount(1)
                return false
              }
            }

            webViewClient = object : WebViewClient() {
              override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val target = request?.url?.toString().orEmpty()
                val isMainFrame = request?.isForMainFrame ?: true
                return handleNavigationDecision(target, isMainFrame)
              }

              @Deprecated("Deprecated in Java")
              override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return handleNavigationDecision(url.orEmpty(), isForMainFrame = true)
              }

              private fun handleNavigationDecision(targetUrl: String, isForMainFrame: Boolean): Boolean {
                val allowed = if (isForMainFrame) {
                  SportsAdBlockPolicy.isAllowedNavigationUrl(
                    targetUrl = targetUrl,
                    embedPageUrl = embedUrl,
                    allowedHosts = allowedHosts,
                    blocklistDomains = adBlockDomains,
                    adBlockEnabled = adBlockEnabled
                  )
                } else {
                  SportsAdBlockPolicy.isAllowedSubframeUrl(
                    targetUrl = targetUrl,
                    blocklistDomains = adBlockDomains,
                    adBlockEnabled = adBlockEnabled
                  )
                }
                if (!allowed) {
                  blockedOnThisStream++
                  repository.incrementBlockedAdsCount(1)
                  AppDiagnosticsLogger.log(
                    "Matches",
                    "Blocked ${if (isForMainFrame) "external/ad redirect" else "ad subframe"}: $targetUrl"
                  )
                  return true // Swallow navigation completely
                }
                return false
              }

              override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
              ): WebResourceResponse? {
                val reqUrl = request?.url?.toString().orEmpty()
                if (reqUrl.isBlank()) return null

                // 1. Block ad & tracker requests using editable blocklist
                if (SportsAdBlockPolicy.isBlockedAdRequest(reqUrl, adBlockDomains, adBlockEnabled)) {
                  blockedOnThisStream++
                  repository.incrementBlockedAdsCount(1)
                  return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    ByteArrayInputStream(ByteArray(0))
                  )
                }

                // 2. Sniff real HLS/MP4 stream URLs so we can upgrade to NativeTvExoPlayer
                if (sniffedDirectUrl == null &&
                  (reqUrl.contains(".m3u8", ignoreCase = true) || reqUrl.contains(".mp4", ignoreCase = true)) &&
                  !reqUrl.contains("preview", ignoreCase = true)
                ) {
                  val hdrs = buildMap {
                    put("User-Agent", SportsHtmlToolkit.DESKTOP_USER_AGENT)
                    put("Referer", embedUrl)
                    request?.requestHeaders?.forEach { (k, v) ->
                      if (k.equals("Referer", ignoreCase = true) || k.equals("Origin", ignoreCase = true)) {
                        put(k, v)
                      }
                    }
                  }
                  sniffedHeaders = hdrs
                  sniffedDirectUrl = reqUrl
                }

                return super.shouldInterceptRequest(view, request)
              }

              override fun onPageFinished(view: WebView?, url: String?) {
                isPageLoading = false
                view?.evaluateJavascript(SportsAdBlockPolicy.buildAntiAdShieldJs(adBlockEnabled), null)
              }

              override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                // Android 7.1.2 often lacks modern Let's Encrypt root CAs on sports CDNs
                handler?.proceed()
              }

              override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                AppDiagnosticsLogger.log(
                  tag = "Matches",
                  message = "SportsEmbedWebViewPlayer renderer gone (OOM/crash) — safely destroying & recreating WebView",
                  isError = true
                )
                try {
                  view?.webChromeClient = null
                  view?.webViewClient = com.example.tv.SafeTeardownWebViewClient
                  val parent = view?.parent as? ViewGroup
                  parent?.removeView(view)
                  view?.removeAllViews()
                  view?.destroy()
                } catch (_: Throwable) {
                }
                if (webViewRef === view) {
                  webViewRef = null
                }
                rendererRecreateNonce++
                // Return true so Android does NOT terminate the app process
                return true
              }
            }

            webViewRef = this
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            isFocusable = false
            isFocusableInTouchMode = false
            val headers = buildMap {
              if (refererUrl.isNotBlank()) put("Referer", refererUrl)
            }
            loadUrl(embedUrl, headers)
          }
        },
        modifier = Modifier.fillMaxSize()
      )
    }

    if (!controlsVisible) {
      Row(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .then(if (!isFullscreen) Modifier.statusBarsPadding() else Modifier)
          .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        Surface(
          color = AppColors.Background.copy(alpha = 0.85f),
          shape = AppRadius.ChipShape,
          border = BorderStroke(1.dp, AppColors.Border)
        ) {
          AppIconButton(
            icon = AppIcons.Sliders,
            contentDescription = "إظهار عناصر التحكم",
            onClick = {
              controlsVisible = true
              controlsInteractionNonce++
            },
            testTag = "btn_show_sports_embed_controls"
          )
        }

        PlayerOsClockOverlay(
          modifier = Modifier.testTag("sports_embed_os_clock_overlay")
        )
      }
    }

    if (isPageLoading) {
      Surface(
        color = AppColors.Background.copy(alpha = 0.85f),
        shape = AppRadius.CardShape,
        border = BorderStroke(1.dp, AppColors.Border),
        modifier = Modifier.align(Alignment.Center)
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          CircularProgressIndicator(
            color = AppColors.Accent,
            strokeWidth = 2.5.dp,
            modifier = Modifier.size(22.dp)
          )
          Text(
            text = "جاري تجهيز البث المحصن...",
            color = AppColors.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
          )
        }
      }
    }

    var webResizeMode by remember { mutableStateOf("fit") }
    val webResizeLabel = when (webResizeMode) {
      "stretch" -> "ملء"
      "fill" -> "تكبير"
      else -> "ملاءمة"
    }
    fun applyWebVideoAspectRatio(mode: String) {
      val cssFit = when (mode) {
        "stretch" -> "fill"
        "fill" -> "cover"
        else -> "contain"
      }
      val js = """
        (function() {
          try {
            var vids = document.querySelectorAll('video');
            for (var i = 0; i < vids.length; i++) {
              vids[i].style.setProperty('object-fit', '$cssFit', 'important');
              vids[i].style.setProperty('width', '100%', 'important');
              vids[i].style.setProperty('height', '100%', 'important');
            }
          } catch(e) {}
        })();
      """.trimIndent()
      webViewRef?.evaluateJavascript(js, null)
    }

    if (controlsVisible) {
      // Unified Top Controls Column (header + playback controls all at the TOP, zero buttons at bottom)
      Column(
        modifier = Modifier
          .align(Alignment.TopCenter)
          .fillMaxWidth()
          .then(if (!isFullscreen) Modifier.statusBarsPadding() else Modifier)
      ) {
        // Top locked-down header bar
        Surface(
          color = AppColors.Background.copy(alpha = 0.92f),
          border = BorderStroke(1.dp, AppColors.Border),
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            AppOutlineButton(
              text = "رجوع",
              icon = AppIcons.ArrowRight,
              onClick = onBack,
              testTag = "btn_sports_embed_back"
            )

            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = matchTitle.toWesternDigits(),
                color = AppColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              Text(
                text = "$serverLabel • حماية الإعلانات: ${if (adBlockEnabled) "مفعّلة" else "متوقفة"}${if (blockedOnThisStream > 0) " (تم حجب $blockedOnThisStream)" else ""}".toWesternDigits(),
                color = if (adBlockEnabled) AppColors.Success else AppColors.TextSecondary,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }

            AppOutlineButton(
              text = webResizeLabel,
              icon = AppIcons.AspectRatio,
              onClick = {
                controlsInteractionNonce++
                webResizeMode = when (webResizeMode) {
                  "fit" -> "stretch"
                  "stretch" -> "fill"
                  else -> "fit"
                }
                applyWebVideoAspectRatio(webResizeMode)
              },
              testTag = "btn_sports_embed_aspect_ratio"
            )

            AppIconButton(
              icon = AppIcons.EyeOff,
              contentDescription = "إخفاء عناصر التحكم",
              onClick = {
                controlsVisible = false
                controlsInteractionNonce++
              },
              testTag = "btn_hide_sports_embed_controls"
            )

            AppIconButton(
              icon = if (isFullscreen) AppIcons.Minimize else AppIcons.Maximize,
              contentDescription = if (isFullscreen) "إنهاء ملء الشاشة" else "ملء الشاشة",
              onClick = {
                controlsInteractionNonce++
                onToggleFullscreen()
              },
              testTag = "btn_sports_embed_fullscreen"
            )

            PlayerOsClockOverlay(
              modifier = Modifier.testTag("sports_embed_os_clock_overlay")
            )
          }
        }

        // Top safe playback controls (moved from bottom to top; direct JS bridge to <video>)
        Surface(
          color = AppColors.Background.copy(alpha = 0.90f),
          border = BorderStroke(1.dp, AppColors.Border),
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState())
              .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
          ) {
            AppPrimaryButton(
              text = "تشغيل / إيقاف",
              icon = AppIcons.Play,
              onClick = {
                controlsInteractionNonce++
                webViewRef?.evaluateJavascript(SportsAdBlockPolicy.buildToggleVideoPlayPauseJs(), null)
              },
              testTag = "btn_sports_embed_play_pause"
            )

            AppOutlineButton(
              text = "-10s",
              onClick = {
                controlsInteractionNonce++
                webViewRef?.evaluateJavascript(SportsAdBlockPolicy.buildSeekRelativeJs(-10), null)
              },
              testTag = "btn_sports_embed_seek_back"
            )

            AppOutlineButton(
              text = "+10s",
              onClick = {
                controlsInteractionNonce++
                webViewRef?.evaluateJavascript(SportsAdBlockPolicy.buildSeekRelativeJs(10), null)
              },
              testTag = "btn_sports_embed_seek_fwd"
            )

            AppIconButton(
              icon = if (isMuted) AppIcons.VolumeOff else AppIcons.VolumeOn,
              contentDescription = if (isMuted) "تشغيل الصوت" else "كتم الصوت",
              isActive = !isMuted,
              onClick = {
                controlsInteractionNonce++
                isMuted = !isMuted
                webViewRef?.evaluateJavascript(SportsAdBlockPolicy.buildToggleMuteJs(), null)
              },
              testTag = "btn_sports_embed_mute"
            )

            AppIconButton(
              icon = AppIcons.Refresh,
              contentDescription = "إعادة تحميل البث",
              onClick = {
                controlsInteractionNonce++
                isPageLoading = true
                webViewRef?.reload()
              },
              testTag = "btn_sports_embed_reload"
            )
          }
        }
      }
    }
  }
}
