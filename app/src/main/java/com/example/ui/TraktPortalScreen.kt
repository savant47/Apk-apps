package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.TraktDeviceCodeResult
import com.example.data.TraktSyncService
import com.example.data.TraktTokenPollResult
import com.example.data.TvPreferencesRepository
import com.example.model.StreamingPortal
import com.example.model.TraktExcludedReason
import com.example.model.TraktParsedLink
import com.example.model.UpNextItem
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

object TraktUrlParser {
  private val showEpisodeRegex = Regex(
    """(?:https?://)?(?:www\.|app\.)?trakt\.tv/shows/([^/?#]+)/seasons/(\d+)/episodes/(\d+)""",
    RegexOption.IGNORE_CASE
  )
  private val showSeasonRegex = Regex(
    """(?:https?://)?(?:www\.|app\.)?trakt\.tv/shows/([^/?#]+)/seasons/(\d+)""",
    RegexOption.IGNORE_CASE
  )
  private val showOnlyRegex = Regex(
    """(?:https?://)?(?:www\.|app\.)?trakt\.tv/shows/([^/?#]+)""",
    RegexOption.IGNORE_CASE
  )
  private val movieRegex = Regex(
    """(?:https?://)?(?:www\.|app\.)?trakt\.tv/movies/([^/?#]+)""",
    RegexOption.IGNORE_CASE
  )

  fun slugToTitle(slug: String): String {
    val cleanSlug = slug
      .substringBefore('?')
      .substringBefore('#')
      .trim('/')
      .replace(Regex("-(?:19|20)\\d{2}$"), "")
    return cleanSlug
      .split('-', '_')
      .filter { it.isNotBlank() }
      .joinToString(" ") { word ->
        word.replaceFirstChar { ch ->
          if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
        }
      }
      .trim()
  }

  fun parse(url: String?): TraktParsedLink? {
    if (url.isNullOrBlank()) return null
    val trimmed = url.trim()

    showEpisodeRegex.find(trimmed)?.let { m ->
      val slug = m.groupValues[1]
      val s = m.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
      val e = m.groupValues[3].toIntOrNull()?.coerceAtLeast(1) ?: 1
      val title = slugToTitle(slug)
      if (title.isNotBlank()) {
        return TraktParsedLink(slug, title, s, e, false, trimmed)
      }
    }
    showSeasonRegex.find(trimmed)?.let { m ->
      val slug = m.groupValues[1]
      val s = m.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
      val title = slugToTitle(slug)
      if (title.isNotBlank()) {
        return TraktParsedLink(slug, title, s, 1, false, trimmed)
      }
    }
    movieRegex.find(trimmed)?.let { m ->
      val slug = m.groupValues[1]
      val title = slugToTitle(slug)
      if (title.isNotBlank()) {
        return TraktParsedLink(slug, title, null, null, true, trimmed)
      }
    }
    showOnlyRegex.find(trimmed)?.let { m ->
      val slug = m.groupValues[1]
      if (slug.lowercase() in setOf("trending", "popular", "favorited", "watched", "collected", "anticipated", "boxoffice")) {
        return null
      }
      val title = slugToTitle(slug)
      if (title.isNotBlank()) {
        return TraktParsedLink(slug, title, 1, 1, false, trimmed)
      }
    }
    return null
  }
}

private data class ActiveDeviceAuthState(
  val deviceCode: String,
  val userCode: String,
  val verificationUrl: String,
  val intervalSec: Int,
  val expiresAtMs: Long
)

/**
 * 100% Native Trakt Integration Screen (Flat Teal Redesign).
 * - Disconnected: Official Trakt OAuth Device Code + QR activation card.
 * - Connected: Single-line summary header (remaining · completed · excluded) + clean 2:3 poster list cards.
 */
@Composable
fun TraktPortalScreen(
  repository: TvPreferencesRepository,
  traktSyncService: TraktSyncService,
  onPlayTraktTarget: (
    showTitle: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    isMovie: Boolean,
    preferredPortal: StreamingPortal
  ) -> Unit,
  onPlayUpNextItem: ((UpNextItem, StreamingPortal) -> Unit)? = null,
  onMarkUpNextItemWatched: (UpNextItem) -> Unit,
  onTraktSyncNow: () -> Unit,
  onTraktCredentialsSaved: (
    clientId: String,
    clientSecret: String,
    accessToken: String,
    refreshToken: String,
    expiresAtMs: Long,
    username: String
  ) -> Unit,
  onTraktDisconnected: () -> Unit,
  onOpenSettings: () -> Unit = {},
  isSyncingNow: Boolean = false,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  val isConnected by repository.traktConnectedFlow.collectAsState()
  val traktUsername by repository.traktUsernameFlow.collectAsState()
  val upNextItems by repository.upNextFlow.collectAsState()
  val traktSyncStats by repository.traktSyncStatsFlow.collectAsState()
  val traktExcludedShows by repository.traktExcludedShowsFlow.collectAsState()
  val traktLastSyncError by repository.traktLastSyncErrorFlow.collectAsState()
  val traktKeysVersion by repository.traktKeysVersionFlow.collectAsState()

  val selectedLaunchPortal = StreamingPortal.WATCH_SERIES
  var markingItemId by remember { mutableStateOf<String?>(null) }
  var showExcludedSheet by remember { mutableStateOf(false) }

  val effectiveClientId = remember(traktKeysVersion) { repository.getTraktClientId() }
  val effectiveClientSecret = remember(traktKeysVersion) { repository.getTraktClientSecret() }
  val hasValidAppKeys = effectiveClientId.isNotBlank()

  var isGeneratingCode by remember { mutableStateOf(false) }
  var authError by remember { mutableStateOf<String?>(null) }
  var activeDeviceAuth by remember { mutableStateOf<ActiveDeviceAuthState?>(null) }
  var remainingSeconds by remember { mutableIntStateOf(0) }
  var codeRefreshNonce by remember { mutableIntStateOf(0) }

  fun copyToClipboard(label: String, value: String) {
    try {
      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
      cm?.setPrimaryClip(ClipData.newPlainText(label, value))
      SafeToast.show(context, "تم نسخ $label")
    } catch (_: Throwable) {}
  }

  fun openExternalTraktUrl(url: String) {
    if (!url.startsWith("https://trakt.tv/") && !url.startsWith("https://auth.trakt.tv/")) return
    try {
      val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(intent)
    } catch (_: Throwable) {
      copyToClipboard("الرابط", url)
    }
  }

  // Auto-generate Device Code when disconnected
  LaunchedEffect(isConnected, effectiveClientId, effectiveClientSecret, codeRefreshNonce) {
    if (isConnected || !hasValidAppKeys) {
      activeDeviceAuth = null
      authError = null
      isGeneratingCode = false
      return@LaunchedEffect
    }
    if (activeDeviceAuth != null && remainingSeconds > 15 && codeRefreshNonce == 0) {
      return@LaunchedEffect
    }
    isGeneratingCode = true
    authError = null
    try {
      when (val res = traktSyncService.requestDeviceCode(effectiveClientId)) {
        is TraktDeviceCodeResult.Success -> {
          activeDeviceAuth = ActiveDeviceAuthState(
            deviceCode = res.deviceCode,
            userCode = res.userCode,
            verificationUrl = res.verificationUrl.ifBlank { TraktSyncService.TRAKT_ACTIVATE_URL },
            intervalSec = res.intervalSec,
            expiresAtMs = System.currentTimeMillis() + (res.expiresInSec * 1000L)
          )
          remainingSeconds = res.expiresInSec
        }
        is TraktDeviceCodeResult.Error -> {
          activeDeviceAuth = null
          authError = res.message
        }
      }
    } finally {
      isGeneratingCode = false
    }
  }

  LaunchedEffect(activeDeviceAuth?.deviceCode) {
    val auth = activeDeviceAuth ?: return@LaunchedEffect
    while (isActive && activeDeviceAuth?.deviceCode == auth.deviceCode) {
      val leftSec = ((auth.expiresAtMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
      remainingSeconds = leftSec
      if (leftSec <= 0) break
      delay(1000L)
    }
  }

  LaunchedEffect(activeDeviceAuth?.deviceCode, effectiveClientId, effectiveClientSecret) {
    val auth = activeDeviceAuth ?: return@LaunchedEffect
    if (!hasValidAppKeys) return@LaunchedEffect
    var pollIntervalMs = (auth.intervalSec.coerceAtLeast(4)) * 1000L
    while (isActive && activeDeviceAuth?.deviceCode == auth.deviceCode) {
      val leftSec = ((auth.expiresAtMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
      if (leftSec <= 0) {
        authError = "انتهت صلاحية كود التفعيل، اضغط لتوليد كود جديد"
        activeDeviceAuth = null
        break
      }

      delay(pollIntervalMs)
      if (!isActive || activeDeviceAuth?.deviceCode != auth.deviceCode) break

      when (
        val pollRes = traktSyncService.pollDeviceToken(
          clientId = effectiveClientId,
          clientSecret = effectiveClientSecret,
          deviceCode = auth.deviceCode
        )
      ) {
        is TraktTokenPollResult.Authorized -> {
          val tokens = pollRes.tokens
          val username = traktSyncService.fetchUserProfile(effectiveClientId, tokens.accessToken)
          repository.saveTraktOAuthCredentials(
            clientId = effectiveClientId,
            clientSecret = effectiveClientSecret,
            accessToken = tokens.accessToken,
            refreshToken = tokens.refreshToken,
            expiresAtMs = tokens.expiresAtMs,
            username = username
          )
          onTraktCredentialsSaved(
            effectiveClientId,
            effectiveClientSecret,
            tokens.accessToken,
            tokens.refreshToken,
            tokens.expiresAtMs,
            username
          )
          activeDeviceAuth = null
          authError = null
          SafeToast.show(
            context,
            if (username.isNotBlank()) "تم ربط حساب Trakt (@$username) بنجاح" else "تم ربط حساب Trakt بنجاح",
            isLong = true
          )
          onTraktSyncNow()
          break
        }
        TraktTokenPollResult.Pending -> Unit
        TraktTokenPollResult.SlowDown -> {
          pollIntervalMs = (pollIntervalMs + 3000L).coerceAtMost(15_000L)
        }
        TraktTokenPollResult.Expired -> {
          authError = "انتهت صلاحية الكود، اضغط لتوليد كود جديد"
          activeDeviceAuth = null
          break
        }
        TraktTokenPollResult.Denied -> {
          authError = "تم رفض الربط من Trakt، يمكنك توليد كود جديد"
          activeDeviceAuth = null
          break
        }
        is TraktTokenPollResult.Error -> {
          authError = pollRes.message
          activeDeviceAuth = null
          break
        }
      }
    }
  }

  val displayedUpNext = remember(upNextItems) {
    upNextItems.filter { item ->
      item.fromTrakt &&
        item.seasonNumber > 0 &&
        item.episodeNumber > 0 &&
        item.firstAiredIso.isNotBlank() &&
        item.watchedCount > 0 &&
        item.totalCount > item.watchedCount
    }
  }

  val totalExcluded = traktSyncStats.completedFilteredCount +
    traktSyncStats.hiddenFilteredCount +
    traktSyncStats.noNextEpisodeFilteredCount

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Box(
      modifier = modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .testTag("trakt_portal_screen")
    ) {
      Column(modifier = Modifier.fillMaxSize()) {
        if (!isConnected) {
          // ===================================================================
          // DISCONNECTED: FLAT TEAL DEVICE CODE + QR ACTIVATION
          // ===================================================================
          Column(
            modifier = Modifier
              .fillMaxSize()
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
          ) {
            AppCardContainer(modifier = Modifier.fillMaxWidth()) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                  Icon(
                    imageVector = AppIcons.Trakt,
                    contentDescription = null,
                    tint = AppColors.Accent,
                    modifier = Modifier.size(22.dp)
                  )
                  Text(
                    text = "ربط حساب Trakt.tv",
                    color = AppColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                  )
                }

                Text(
                  text = "امسح رمز QR بهاتفك أو افتح رابط التفعيل وأدخل الكود لربط حسابك ومزامنة حلقاتك تلقائياً.",
                  color = AppColors.TextSecondary,
                  fontSize = 13.5.sp,
                  lineHeight = 20.sp
                )

                if (!hasValidAppKeys) {
                  AppStatusState(
                    message = "خدمة ربط Trakt بانتظار إضافة مفاتيح التطبيق من الإعدادات المتقدمة",
                    icon = AppIcons.Settings,
                    actionLabel = "فتح الإعدادات",
                    onAction = onOpenSettings,
                    testTag = "trakt_unconfigured_card"
                  )
                } else if (isGeneratingCode && activeDeviceAuth == null) {
                  AppStatusState(
                    message = "جاري تجهيز كود التفعيل ورمز QR...",
                    isLoading = true
                  )
                } else {
                  val deviceAuth = activeDeviceAuth
                  if (deviceAuth != null) {
                    val activateUrl = deviceAuth.verificationUrl.ifBlank { TraktSyncService.TRAKT_ACTIVATE_URL }
                    Surface(
                      color = AppColors.SurfaceAlt,
                      shape = AppRadius.CardShape,
                      border = BorderStroke(1.dp, AppColors.Border),
                      modifier = Modifier
                        .fillMaxWidth()
                        .testTag("trakt_active_code_card")
                    ) {
                      BoxWithConstraints(
                        modifier = Modifier
                          .fillMaxWidth()
                          .padding(16.dp)
                      ) {
                        val isWide = maxWidth >= 520.dp
                        if (isWide) {
                          Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                            verticalAlignment = Alignment.CenterVertically
                          ) {
                            TraktQrActivationBlock(url = activateUrl, qrSize = 160.dp)
                            TraktCodeAndActionsColumn(
                              userCode = deviceAuth.userCode,
                              activateUrl = activateUrl,
                              remainingSeconds = remainingSeconds,
                              isRefreshing = isGeneratingCode,
                              onCopyCode = { copyToClipboard("كود التفعيل", deviceAuth.userCode) },
                              onOpenActivate = { openExternalTraktUrl(activateUrl) },
                              onRefreshCode = { codeRefreshNonce++ },
                              modifier = Modifier.weight(1f)
                            )
                          }
                        } else {
                          Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                          ) {
                            TraktQrActivationBlock(url = activateUrl, qrSize = 164.dp)
                            TraktCodeAndActionsColumn(
                              userCode = deviceAuth.userCode,
                              activateUrl = activateUrl,
                              remainingSeconds = remainingSeconds,
                              isRefreshing = isGeneratingCode,
                              onCopyCode = { copyToClipboard("كود التفعيل", deviceAuth.userCode) },
                              onOpenActivate = { openExternalTraktUrl(activateUrl) },
                              onRefreshCode = { codeRefreshNonce++ },
                              modifier = Modifier.fillMaxWidth()
                            )
                          }
                        }
                      }
                    }
                  }

                  if (!authError.isNullOrBlank()) {
                    AppStatusState(
                      message = authError ?: "",
                      icon = AppIcons.AlertCircle,
                      isError = true,
                      actionLabel = "توليد كود جديد",
                      onAction = { codeRefreshNonce++ },
                      testTag = "btn_trakt_retry_code"
                    )
                  }
                }
              }
            }
          }
        } else {
          // ===================================================================
          // CONNECTED: SINGLE-LINE SUMMARY BAR + FLAT POSTER LIST
          // ===================================================================
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 8.dp)
              .testTag("trakt_sync_stats_banner"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            // Single compact summary line: "9 متبقي · 11 مكتمل · 2 مستبعد"
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              modifier = Modifier.weight(1f)
            ) {
              Text(
                text = "${displayedUpNext.size} متبقي".toWesternDigits(),
                color = AppColors.Accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
              )
              Text(
                text = "·",
                color = AppColors.TextSecondary,
                fontSize = 13.sp
              )
              Text(
                text = "${traktSyncStats.completedFilteredCount} مكتمل".toWesternDigits(),
                color = AppColors.TextSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
              )
              Text(
                text = "·",
                color = AppColors.TextSecondary,
                fontSize = 13.sp
              )
              val excludedInteraction = remember { MutableInteractionSource() }
              val isExcludedFocused by excludedInteraction.collectIsFocusedAsState()
              Surface(
                onClick = { showExcludedSheet = true },
                interactionSource = excludedInteraction,
                color = if (isExcludedFocused) AppColors.SurfaceAlt else Color.Transparent,
                shape = AppRadius.ChipShape,
                border = if (isExcludedFocused) BorderStroke(2.dp, AppColors.Accent) else null,
                modifier = Modifier
                  .heightIn(min = 36.dp)
                  .testTag("btn_trakt_excluded_info")
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                  Text(
                    text = "$totalExcluded مستبعد".toWesternDigits(),
                    color = if (totalExcluded > 0) AppColors.TextPrimary else AppColors.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false
                  )
                  Icon(
                    imageVector = AppIcons.Info,
                    contentDescription = "سبب الاستبعاد",
                    tint = AppColors.TextSecondary,
                    modifier = Modifier.size(15.dp)
                  )
                }
              }
            }

            // Manual Sync Now button and disconnect button in Trakt tab header
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              AppOutlineButton(
                text = if (isSyncingNow) "جاري المزامنة..." else "مزامنة الآن",
                icon = AppIcons.Refresh,
                onClick = onTraktSyncNow,
                enabled = !isSyncingNow,
                borderColor = AppColors.Accent,
                contentColor = AppColors.Accent,
                testTag = "btn_trakt_header_sync_now"
              )
              AppIconButton(
                icon = AppIcons.LogOut,
                contentDescription = if (traktUsername.isNotBlank()) "فصل حساب @$traktUsername" else "فصل حساب Trakt",
                tint = AppColors.TextSecondary,
                onClick = {
                  repository.disconnectTrakt(clearAppKeys = false)
                  onTraktDisconnected()
                  SafeToast.show(context, "تم فصل حساب Trakt")
                },
                testTag = "btn_trakt_disconnect"
              )
            }
          }

          HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

          // Error Banner if sync failed
          if (!traktLastSyncError.isNullOrBlank()) {
            Surface(
              color = AppColors.DangerSubtle,
              shape = AppRadius.ButtonShape,
              border = BorderStroke(1.dp, AppColors.Danger),
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("trakt_sync_error_banner")
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  text = (traktLastSyncError ?: "").toWesternDigits(),
                  color = AppColors.Danger,
                  fontSize = 12.5.sp,
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.weight(1f),
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(8.dp))
                AppOutlineButton(
                  text = "إعادة",
                  borderColor = AppColors.Danger,
                  contentColor = AppColors.Danger,
                  onClick = onTraktSyncNow
                )
              }
            }
          }

          // Up Next List
          if (displayedUpNext.isEmpty()) {
            Box(
              modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
              contentAlignment = Alignment.Center
            ) {
              AppStatusState(
                message = if (isSyncingNow) "جاري مزامنة حلقاتك من Trakt..." else "لا توجد حلقات متبقية حالياً",
                icon = AppIcons.Trakt,
                isLoading = isSyncingNow,
                actionLabel = if (isSyncingNow) null else "مزامنة الآن",
                onAction = if (isSyncingNow) null else onTraktSyncNow
              )
            }
          } else {
            LazyColumn(
              modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("trakt_next_to_watch_list"),
              contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
              items(displayedUpNext, key = { it.id }) { item ->
                TraktNextToWatchCard(
                  item = item,
                  isMarkingWatched = markingItemId == item.id,
                  onPlay = {
                    val directHandler = onPlayUpNextItem
                    if (directHandler != null) {
                      directHandler(item, selectedLaunchPortal)
                    } else {
                      onPlayTraktTarget(
                        item.showTitle,
                        item.seasonNumber,
                        item.episodeNumber,
                        false,
                        selectedLaunchPortal
                      )
                    }
                  },
                  onMarkWatched = {
                    if (markingItemId != null) return@TraktNextToWatchCard
                    markingItemId = item.id
                    onMarkUpNextItemWatched(item)
                    scope.launch {
                      delay(800L)
                      if (markingItemId == item.id) markingItemId = null
                    }
                  }
                )
              }
            }
          }
        }
      }

      // Excluded shows detail bottom sheet
      if (showExcludedSheet) {
        AppBottomSheetContainer(
          title = "المستبعد ($totalExcluded)".toWesternDigits(),
          subtitle = "مسلسلات مكتملة أو مخفية أو بانتظار عرض الحلقة القادمة",
          onDismiss = { showExcludedSheet = false },
          testTag = "trakt_excluded_sheet"
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 380.dp)
              .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Text(
              text = "مكتمل: ${traktSyncStats.completedFilteredCount} · مخفي: ${traktSyncStats.hiddenFilteredCount} · لم تُعرض بعد: ${traktSyncStats.noNextEpisodeFilteredCount}".toWesternDigits(),
              color = AppColors.TextSecondary,
              fontSize = 12.5.sp,
              fontWeight = FontWeight.SemiBold
            )

            if (traktExcludedShows.isNotEmpty()) {
              traktExcludedShows.forEachIndexed { idx, ex ->
                val dateHint = ex.nextFirstAiredIso.take(10).takeIf { it.length == 10 }
                val sub = buildString {
                  append(ex.reason.labelAr)
                  if (ex.nextEpisodeLabel.isNotBlank()) append(" (${ex.nextEpisodeLabel})")
                  if (dateHint != null) append(" · $dateHint")
                }
                val badge = if (ex.airedCount > 0) "${ex.watchedCount}/${ex.airedCount}" else null
                AppListRow(
                  icon = when (ex.reason) {
                    TraktExcludedReason.COMPLETED -> AppIcons.Check
                    TraktExcludedReason.HIDDEN_ON_TRAKT -> AppIcons.EyeOff
                    TraktExcludedReason.NO_AIRED_NEXT_EPISODE -> AppIcons.Clock
                  },
                  iconTint = when (ex.reason) {
                    TraktExcludedReason.COMPLETED -> AppColors.Success
                    TraktExcludedReason.HIDDEN_ON_TRAKT -> AppColors.Danger
                    TraktExcludedReason.NO_AIRED_NEXT_EPISODE -> AppColors.Accent
                  },
                  title = ex.showTitle,
                  subtitle = sub,
                  badgeText = badge,
                  showDivider = idx < traktExcludedShows.lastIndex
                )
              }
            } else if (totalExcluded > 0) {
              AppStatusState(
                message = "اضغط مزامنة من الشريط العلوي لعرض أسماء المسلسلات المستبعدة بالتفصيل",
                icon = AppIcons.Refresh,
                actionLabel = "مزامنة الآن",
                onAction = {
                  showExcludedSheet = false
                  onTraktSyncNow()
                }
              )
            } else {
              AppStatusState(
                message = "لا توجد مسلسلات مستبعدة حالياً",
                icon = AppIcons.Check
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun TraktNextToWatchCard(
  item: UpNextItem,
  isMarkingWatched: Boolean,
  onPlay: () -> Unit,
  onMarkWatched: () -> Unit
) {
  val seasonCode = item.seasonNumber.toString().padStart(2, '0')
  val epCode = item.episodeNumber.toString().padStart(2, '0')
  val episodeLine = if (item.episodeTitle.isNotBlank()) {
    "S${seasonCode}E${epCode} · ${item.episodeTitle}"
  } else {
    "S${seasonCode}E${epCode}"
  }

  val progressFraction = if (item.totalCount > 0) {
    (item.watchedCount.toFloat() / item.totalCount.toFloat()).coerceIn(0f, 1f)
  } else null

  val leftCount = if (item.totalCount > 0) (item.totalCount - item.watchedCount).coerceAtLeast(0) else 0
  val lastDate = item.lastWatchedAtIso.take(10)
  val metaLine = buildString {
    if (item.totalCount > 0) {
      append("${item.watchedCount}/${item.totalCount} ($leftCount left)")
    }
    if (lastDate.isNotBlank()) {
      if (isNotEmpty()) append(" · ")
      append(lastDate)
    }
  }

  AppPosterListCard(
    title = item.showTitle,
    posterUrl = item.posterUrl,
    subtitle = episodeLine,
    metaLine = metaLine,
    progressFraction = progressFraction,
    onClick = onPlay,
    testTag = "trakt_next_row_${item.id}",
    trailingActions = {
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        val playInteraction = remember { MutableInteractionSource() }
        val isPlayFocused by playInteraction.collectIsFocusedAsState()
        Surface(
          onClick = onPlay,
          interactionSource = playInteraction,
          color = if (isPlayFocused) AppColors.Accent else AppColors.AccentSubtle,
          shape = AppRadius.ButtonShape,
          border = BorderStroke(
            width = if (isPlayFocused) 2.dp else 1.dp,
            color = AppColors.Accent
          ),
          modifier = Modifier
            .height(38.dp)
            .testTag("btn_trakt_row_play_${item.id}")
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            Icon(
              imageVector = AppIcons.Play,
              contentDescription = "تشغيل",
              tint = if (isPlayFocused) AppColors.OnAccent else AppColors.Accent,
              modifier = Modifier.size(16.dp)
            )
            Text(
              text = "تشغيل",
              color = if (isPlayFocused) AppColors.OnAccent else AppColors.TextPrimary,
              fontSize = 12.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false
            )
          }
        }

        if (isMarkingWatched) {
          Surface(
            color = AppColors.SurfaceAlt,
            shape = AppRadius.ButtonShape,
            border = BorderStroke(1.dp, AppColors.Success),
            modifier = Modifier
              .width(64.dp)
              .height(38.dp)
          ) {
            Box(contentAlignment = Alignment.Center) {
              CircularProgressIndicator(
                color = AppColors.Success,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp)
              )
            }
          }
        } else {
          val watchedInteraction = remember { MutableInteractionSource() }
          val isWatchedFocused by watchedInteraction.collectIsFocusedAsState()
          Surface(
            onClick = onMarkWatched,
            interactionSource = watchedInteraction,
            color = if (isWatchedFocused) AppColors.Success.copy(alpha = 0.22f) else AppColors.SurfaceAlt,
            shape = AppRadius.ButtonShape,
            border = BorderStroke(
              width = if (isWatchedFocused) 2.dp else 1.dp,
              color = if (isWatchedFocused) AppColors.Accent else AppColors.Success.copy(alpha = 0.7f)
            ),
            modifier = Modifier
              .height(38.dp)
              .testTag("btn_trakt_row_watched_${item.id}")
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
              Icon(
                imageVector = AppIcons.Check,
                contentDescription = "تم",
                tint = AppColors.Success,
                modifier = Modifier.size(15.dp)
              )
              Text(
                text = "تم",
                color = AppColors.Success,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
              )
            }
          }
        }
      }
    }
  )
}

@Composable
private fun TraktQrActivationBlock(
  url: String,
  qrSize: Dp
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    Surface(
      color = AppColors.TextPrimary,
      shape = AppRadius.CardShape,
      border = BorderStroke(1.dp, AppColors.Border),
      modifier = Modifier.testTag("trakt_qr_code_card")
    ) {
      Box(
        modifier = Modifier.padding(10.dp),
        contentAlignment = Alignment.Center
      ) {
        LocalQrCodeCanvas(content = url, size = qrSize)
      }
    }
    Text(
      text = "امسح الكود بكاميرا الهاتف",
      color = AppColors.TextSecondary,
      fontSize = 12.5.sp,
      fontWeight = FontWeight.Medium
    )
  }
}

@Composable
private fun TraktCodeAndActionsColumn(
  userCode: String,
  activateUrl: String,
  remainingSeconds: Int,
  isRefreshing: Boolean,
  onCopyCode: () -> Unit,
  onOpenActivate: () -> Unit,
  onRefreshCode: () -> Unit,
  modifier: Modifier = Modifier
) {
  Column(
    modifier = modifier,
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    Text(
      text = "أدخل هذا الكود في صفحة التفعيل:",
      color = AppColors.TextSecondary,
      fontSize = 13.5.sp,
      fontWeight = FontWeight.Medium,
      textAlign = TextAlign.Center
    )

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
      Surface(
        color = AppColors.Surface,
        shape = AppRadius.CardShape,
        border = BorderStroke(1.dp, AppColors.Accent)
      ) {
        Text(
          text = userCode.toWesternDigits(),
          color = AppColors.Accent,
          fontSize = 30.sp,
          fontWeight = FontWeight.Bold,
          fontFamily = FontFamily.Monospace,
          letterSpacing = 4.sp,
          modifier = Modifier
            .padding(horizontal = 24.dp, vertical = 12.dp)
            .testTag("trakt_activation_code_text")
        )
      }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
      Text(
        text = activateUrl.removePrefix("https://"),
        color = AppColors.TextSecondary,
        fontSize = 13.sp,
        fontFamily = FontFamily.Monospace
      )
    }

    AppPrimaryButton(
      text = "فتح رابط التفعيل (trakt.tv/activate)",
      onClick = onOpenActivate,
      modifier = Modifier.fillMaxWidth(),
      testTag = "btn_trakt_open_activate"
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      AppOutlineButton(
        text = "نسخ الكود",
        icon = AppIcons.Copy,
        onClick = onCopyCode,
        modifier = Modifier.weight(1f),
        testTag = "btn_trakt_copy_code"
      )
      AppOutlineButton(
        text = "كود جديد",
        icon = AppIcons.Refresh,
        enabled = !isRefreshing,
        onClick = onRefreshCode,
        modifier = Modifier.weight(1f),
        testTag = "btn_trakt_refresh_code"
      )
    }

    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      CircularProgressIndicator(
        color = AppColors.Accent,
        strokeWidth = 2.dp,
        modifier = Modifier.size(16.dp)
      )
      val mins = remainingSeconds / 60
      val secs = remainingSeconds % 60
      Text(
        text = "بانتظار موافقتك على Trakt... (%02d:%02d)".format(Locale.US, mins, secs).toWesternDigits(),
        color = AppColors.TextSecondary,
        fontSize = 12.5.sp
      )
    }
  }
}

@Composable
private fun LocalQrCodeCanvas(
  content: String,
  size: Dp
) {
  val matrix = remember(content) {
    try {
      val hints = mapOf(EncodeHintType.MARGIN to 1)
      QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 33, 33, hints)
    } catch (_: Throwable) {
      null
    }
  }
  val bg = AppColors.TextPrimary
  val fg = AppColors.Background
  Canvas(modifier = Modifier.size(size)) {
    drawRect(color = bg)
    val m = matrix ?: return@Canvas
    val cols = m.width.coerceAtLeast(1)
    val rows = m.height.coerceAtLeast(1)
    val cellW = this.size.width / cols
    val cellH = this.size.height / rows
    for (y in 0 until rows) {
      for (x in 0 until cols) {
        if (m.get(x, y)) {
          drawRect(
            color = fg,
            topLeft = Offset(x * cellW, y * cellH),
            size = Size(cellW + 0.5f, cellH + 0.5f)
          )
        }
      }
    }
  }
}
