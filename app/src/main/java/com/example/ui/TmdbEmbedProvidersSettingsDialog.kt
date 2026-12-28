package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.TmdbEmbedProviders
import com.example.ui.theme.AppColors
import com.example.ui.theme.toWesternDigits

/**
 * Settings screen for the 19 TMDB-ID-based embed providers:
 * - On/off toggle per provider.
 * - Live per-provider success counter (dead ones sink to the bottom automatically).
 */
@Composable
fun TmdbEmbedProvidersSettingsDialog(
  onDismiss: () -> Unit
) {
  BackHandler(onBack = onDismiss)

  val context = LocalContext.current
  val version by TmdbEmbedProviders.stateVersion.collectAsState()
  val backFocusRequester = remember { FocusRequester() }

  val states = remember(version) {
    TmdbEmbedProviders.getAllStates(context)
  }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    TvOverlayFocusTrap(
      initialFocusRequester = backFocusRequester,
      fallbackFocusRequester = backFocusRequester,
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .testTag("tmdb_embed_providers_dialog")
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = "مصادر TMDB (${states.count { it.enabled }}/${states.size})".toWesternDigits(),
          subtitle = "تفعيل/إيقاف وترتيب تلقائي حسب النجاح",
          onBack = onDismiss,
          backButtonFocusRequester = backFocusRequester,
          testTag = "tmdb_providers_header"
        )

        LazyColumn(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          item(key = "tmdb_providers_card") {
            AppCardContainer {
              states.forEachIndexed { idx, state ->
                val p = state.provider
                AppListRow(
                  icon = AppIcons.Film,
                  title = p.displayName,
                  subtitle = "نجاح: ${state.successCount} • ${p.movieUrlTemplate.removePrefix("https://").substringBefore("/")}".toWesternDigits(),
                  badgeText = if (state.successCount > 0) "${state.successCount}" else null,
                  checked = state.enabled,
                  onCheckedChange = { enabled ->
                    TmdbEmbedProviders.setEnabled(context, p.id, enabled)
                  },
                  showDivider = idx < states.lastIndex,
                  testTag = "tmdb_provider_row_${p.id}"
                )
              }
            }
          }
        }
      }
    }
  }
}
