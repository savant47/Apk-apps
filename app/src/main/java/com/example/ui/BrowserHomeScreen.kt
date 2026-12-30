package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AppDisplayMode
import com.example.data.TvPreferencesRepository
import com.example.model.AppMainTab
import com.example.model.ControlMode
import com.example.model.QuickWebSite
import com.example.model.SmartOmniboxResolver
import com.example.model.StreamingPortal
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

@Composable
fun AppMainTabSwitcherBar(
  selectedTab: AppMainTab,
  onSelectTab: (AppMainTab) -> Unit,
  controlMode: ControlMode,
  displayMode: AppDisplayMode,
  onToggleControlMode: () -> Unit,
  onOpenDisplayMode: () -> Unit,
  onOpenBookmarks: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenSurahAlKahf: () -> Unit = {},
  onOpenAdBlock: () -> Unit,
  onOpenUpdate: () -> Unit = {},
  onOpenDiagnostics: () -> Unit = {},
  accountDisplayName: String = "",
  onOpenAccount: () -> Unit = {},
  onOpenCast: () -> Unit = {},
  isCastConnected: Boolean = false,
  onOpenSettings: () -> Unit = {},
  onTraktSyncNow: () -> Unit = {},
  isSyncingTrakt: Boolean = false,
  showBrowserTab: Boolean = true,
  showTraktTab: Boolean = true,
  showMatchesTab: Boolean = true,
  repository: TvPreferencesRepository? = null,
  downFocusRequester: FocusRequester? = null,
  modifier: Modifier = Modifier
) {
  val isWideTopBar = LocalConfiguration.current.screenWidthDp >= 600
  Column(
    modifier = modifier
      .fillMaxWidth()
      .background(AppColors.TopBarBg)
  ) {
    // 1. SINGLE Real Top Bar (Logo + Clock/Weather + Utility actions)
    if (isWideTopBar) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 24.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Image(
            painter = painterResource(id = R.drawable.ic_asser_tv_logo),
            contentDescription = "Asser TV Logo",
            modifier = Modifier
              .size(30.dp)
              .clip(AppRadius.ButtonShape)
          )
          Text(
            text = "Asser TV",
            color = AppColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
          )
        }
        if (repository != null) {
          ClockWeatherWidget(
            repository = repository,
            compact = false,
            modifier = Modifier.padding(horizontal = 10.dp)
          )
        }
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)
        ) {
        if (selectedTab == AppMainTab.TRAKT) {
          if (isSyncingTrakt) {
            Box(
              modifier = Modifier
                .size(36.dp)
                .clip(AppRadius.PillShape)
                .background(AppColors.ToolbarButtonBg)
                .border(1.dp, AppColors.Border, AppRadius.PillShape)
                .testTag("top_chip_trakt_sync"),
              contentAlignment = Alignment.Center
            ) {
              CircularProgressIndicator(
                color = AppColors.Accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp)
              )
            }
          } else {
            PlayerToolbarCapsuleButton(
              icon = AppIcons.Refresh,
              contentDescription = "مزامنة Trakt الآن",
              onClick = onTraktSyncNow,
              isActive = false,
              testTag = "top_chip_trakt_sync"
            )
          }
        }

        PlayerToolbarCapsuleButton(
          icon = com.example.cast.CastIcons.Cast,
          contentDescription = if (isCastConnected) "متصل بالشاشة — فتح الريموت" else "البث إلى الشاشة",
          onClick = onOpenCast,
          isActive = isCastConnected,
          iconTint = if (isCastConnected) AppColors.Success else null,
          testTag = "top_chip_cast"
        )

        PlayerToolbarCapsuleButton(
          icon = AppIcons.User,
          contentDescription = if (accountDisplayName.isNotBlank()) "حسابي: $accountDisplayName" else "الحساب",
          onClick = onOpenAccount,
          isActive = accountDisplayName.isNotBlank(),
          testTag = "top_chip_account"
        )

        PlayerToolbarCapsuleButton(
          icon = AppIcons.Bookmark,
          contentDescription = "المفضلة",
          onClick = onOpenBookmarks,
          testTag = "top_chip_bookmarks"
        )

        PlayerToolbarCapsuleButton(
          icon = AppIcons.History,
          contentDescription = "السجل",
          onClick = onOpenHistory,
          testTag = "top_chip_history"
        )

        PlayerToolbarCapsuleButton(
          icon = AppIcons.Settings,
          contentDescription = "الإعدادات",
          onClick = onOpenSettings,
          testTag = "top_chip_settings_gear"
        )
      }
      }
    } else {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Image(
              painter = painterResource(id = R.drawable.ic_asser_tv_logo),
              contentDescription = "Asser TV Logo",
              modifier = Modifier
                .size(28.dp)
                .clip(AppRadius.ButtonShape)
            )
            Text(
              text = "Asser TV",
              color = AppColors.TextPrimary,
              fontSize = 16.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false
            )
          }
          if (repository != null) {
            ClockWeatherWidget(repository = repository, compact = true)
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
          verticalAlignment = Alignment.CenterVertically
        ) {
          if (selectedTab == AppMainTab.TRAKT) {
            PlayerToolbarCapsuleButton(
              icon = AppIcons.Refresh,
              contentDescription = "مزامنة Trakt الآن",
              onClick = onTraktSyncNow,
              isActive = isSyncingTrakt,
              testTag = "top_chip_trakt_sync_m"
            )
          }
          PlayerToolbarCapsuleButton(
            icon = com.example.cast.CastIcons.Cast,
            contentDescription = if (isCastConnected) "متصل بالشاشة — فتح الريموت" else "البث إلى الشاشة",
            onClick = onOpenCast,
            isActive = isCastConnected,
            iconTint = if (isCastConnected) AppColors.Success else null,
            testTag = "top_chip_cast_m"
          )
          PlayerToolbarCapsuleButton(
            icon = AppIcons.User,
            contentDescription = if (accountDisplayName.isNotBlank()) "حسابي: $accountDisplayName" else "الحساب",
            onClick = onOpenAccount,
            isActive = accountDisplayName.isNotBlank(),
            testTag = "top_chip_account_m"
          )
          PlayerToolbarCapsuleButton(
            icon = AppIcons.Bookmark,
            contentDescription = "المفضلة",
            onClick = onOpenBookmarks,
            testTag = "top_chip_bookmarks_m"
          )
          PlayerToolbarCapsuleButton(
            icon = AppIcons.History,
            contentDescription = "السجل",
            onClick = onOpenHistory,
            testTag = "top_chip_history_m"
          )
          PlayerToolbarCapsuleButton(
            icon = AppIcons.Settings,
            contentDescription = "الإعدادات",
            onClick = onOpenSettings,
            testTag = "top_chip_settings_gear_m"
          )
        }
      }
    }

    // 2. Navigation Tabs directly under Top Bar (Asser TV Home is permanently pinned; others toggleable)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 10.dp)
        .padding(bottom = 7.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      if (showBrowserTab) {
        MainModeTabItem(
          title = "المتصفح",
          subtitle = "بحث جوجل",
          icon = AppIcons.Globe,
          isSelected = selectedTab == AppMainTab.BROWSER,
          onClick = { onSelectTab(AppMainTab.BROWSER) },
          testTag = "tab_asser_browser",
          downFocusRequester = downFocusRequester,
          modifier = Modifier.weight(1f)
        )
      }

      MainModeTabItem(
        title = "Asser TV",
        subtitle = "أفلام ومسلسلات",
        icon = AppIcons.Tv,
        isSelected = selectedTab == AppMainTab.ASSER_TV,
        onClick = { onSelectTab(AppMainTab.ASSER_TV) },
        testTag = "tab_asser_tv",
        downFocusRequester = downFocusRequester,
        modifier = Modifier.weight(1f)
      )

      if (showTraktTab) {
        MainModeTabItem(
          title = "Trakt",
          subtitle = "متابعة الحلقات",
          icon = AppIcons.Trakt,
          isSelected = selectedTab == AppMainTab.TRAKT,
          onClick = { onSelectTab(AppMainTab.TRAKT) },
          testTag = "tab_trakt",
          downFocusRequester = downFocusRequester,
          modifier = Modifier.weight(1f)
        )
      }

      if (showMatchesTab) {
        MainModeTabItem(
          title = "المباريات",
          subtitle = "بث مباشر",
          icon = AppIcons.Football,
          isSelected = selectedTab == AppMainTab.MATCHES,
          onClick = { onSelectTab(AppMainTab.MATCHES) },
          testTag = "tab_matches",
          downFocusRequester = downFocusRequester,
          modifier = Modifier.weight(1f)
        )
      }
    }

    HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
  }
}

@Composable
private fun MainModeTabItem(
  title: String,
  subtitle: String,
  icon: ImageVector,
  isSelected: Boolean,
  onClick: () -> Unit,
  testTag: String,
  downFocusRequester: FocusRequester? = null,
  modifier: Modifier = Modifier
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  val bgColor = when {
    isFocused || isSelected -> AppColors.AccentSubtle
    else -> AppColors.Surface
  }
  val borderColor = when {
    isFocused || isSelected -> AppColors.Accent
    else -> AppColors.Border
  }
  val borderWidth = if (isFocused || isSelected) 2.dp else 1.dp
  val contentColor = if (isSelected || isFocused) AppColors.Accent else AppColors.TextPrimary
  val iconTint = if (isSelected || isFocused) AppColors.Accent else AppColors.TextSecondary

  Box(
    modifier = modifier
      .heightIn(min = 38.dp)
      .clip(AppRadius.ButtonShape)
      .background(bgColor)
      .border(
        width = borderWidth,
        color = borderColor,
        shape = AppRadius.ButtonShape
      )
      .then(
        if (downFocusRequester != null) {
          Modifier
            .focusProperties { down = downFocusRequester }
            .onPreviewKeyEvent { keyEvent ->
              if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.DirectionDown) {
                runCatching { downFocusRequester.requestFocus() }.isSuccess
              } else {
                false
              }
            }
        } else {
          Modifier
        }
      )
      .clickable(interactionSource = interactionSource, indication = null) { onClick() }
      .focusable(interactionSource = interactionSource)
      .padding(horizontal = 6.dp, vertical = 5.dp)
      .testTag(testTag),
    contentAlignment = Alignment.Center
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
      Icon(
        imageVector = icon,
        contentDescription = "$title - $subtitle",
        tint = iconTint,
        modifier = Modifier.size(17.dp)
      )
      Text(
        text = title,
        color = contentColor,
        fontSize = 12.5.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

@Composable
fun BrowserHomeScreen(
  repository: TvPreferencesRepository,
  onOpenWebUrl: (url: String, title: String) -> Unit,
  onSwitchToAsserTv: () -> Unit,
  onOpenBookmarks: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenSurahAlKahf: () -> Unit = {},
  omniboxFocusRequester: FocusRequester = remember { FocusRequester() },
  modifier: Modifier = Modifier
) {
  var omniboxInput by remember { mutableStateOf("") }
  val keyboardController = LocalSoftwareKeyboardController.current
  val focusManager = LocalFocusManager.current

  val displayMode by repository.displayModeFlow.collectAsState()
  val configuration = LocalConfiguration.current
  val isMobileLayout = displayMode == AppDisplayMode.MOBILE || configuration.screenWidthDp < 600

  val history by repository.historyFlow.collectAsState()
  val bookmarks by repository.bookmarksFlow.collectAsState()

  val quickWebSites = remember {
    listOf(
      QuickWebSite("surah_kahf", "سورة الكهف", "Surah Al-Kahf", "asser://surah_kahf", 0L),
      QuickWebSite("youtube", "يوتيوب", "YouTube", "https://www.youtube.com", 0L),
      QuickWebSite("kooora", "كووورة", "Kooora Sports", "https://www.kooora.com", 0L),
      QuickWebSite("yallakora", "يلا كورة", "YallaKora", "https://www.yallakora.com", 0L),
      QuickWebSite("wikipedia", "ويكيبيديا", "Wikipedia", "https://ar.wikipedia.org", 0L),
      QuickWebSite("translate", "ترجمة جوجل", "Google Translate", "https://translate.google.com", 0L),
      QuickWebSite("youm7", "أخبار اليوم", "News Portal", "https://www.youm7.com", 0L),
      QuickWebSite("facebook", "فيسبوك", "Facebook", "https://www.facebook.com", 0L),
      QuickWebSite("google", "بحث جوجل", "Google Search", "https://www.google.com", 0L)
    )
  }

  val googleQuickChips = remember {
    listOf(
      "أخبار اليوم مباشر",
      "مباريات اليوم",
      "طقس اليوم",
      "يوتيوب",
      "ترجمة جوجل",
      "مواقيت الصلاة",
      "أسعار العملات"
    )
  }

  fun submitOmnibox(forceGoogleSearch: Boolean = false) {
    val raw = omniboxInput.trim()
    keyboardController?.hide()
    focusManager.clearFocus()
    if (raw.isBlank()) {
      onOpenWebUrl("https://www.google.com", "Google")
      return
    }
    val targetUrl = if (forceGoogleSearch) {
      SmartOmniboxResolver.buildGoogleSearchUrl(raw)
    } else {
      SmartOmniboxResolver.resolveInputToUrl(raw)
    }
    val label = if (targetUrl.contains("google.com/search")) "بحث جوجل: $raw" else raw
    onOpenWebUrl(targetUrl, label)
  }

  val browserListState = rememberLazyListState()
  LazyColumn(
    state = browserListState,
    modifier = modifier
      .fillMaxSize()
      .background(AppColors.Background)
      .universalVerticalMouseScroll(browserListState)
      .testTag("asser_browser_home_screen"),
    contentPadding = PaddingValues(horizontal = if (isMobileLayout) 12.dp else 20.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp)
  ) {
    // 1. Search & Omnibox Card
    item {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 720.dp)
          .clip(AppRadius.CardShape)
          .background(AppColors.Surface)
          .border(1.dp, AppColors.Border, AppRadius.CardShape)
          .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(
            imageVector = AppIcons.Globe,
            contentDescription = null,
            tint = AppColors.Accent,
            modifier = Modifier.size(20.dp)
          )
          Text(
            text = "متصفح Google",
            color = AppColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }

        OutlinedTextField(
          value = omniboxInput,
          onValueChange = { omniboxInput = it },
          textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium),
          placeholder = {
            Text(
              text = "ابحث أو اكتب رابطاً...",
              color = AppColors.TextSecondary,
              fontSize = 14.5.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          },
          leadingIcon = {
            Icon(
              imageVector = AppIcons.Search,
              contentDescription = "بحث",
              tint = AppColors.Accent,
              modifier = Modifier.size(20.dp)
            )
          },
          trailingIcon = {
            if (omniboxInput.isNotEmpty()) {
              AppIconButton(
                icon = AppIcons.Close,
                contentDescription = "مسح",
                onClick = { omniboxInput = "" }
              )
            }
          },
          singleLine = true,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
          keyboardActions = KeyboardActions(onSearch = { submitOmnibox(false) }),
          colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = AppColors.Background,
            unfocusedContainerColor = AppColors.Background,
            focusedBorderColor = AppColors.Accent,
            unfocusedBorderColor = AppColors.Accent,
            focusedTextColor = AppColors.TextPrimary,
            unfocusedTextColor = AppColors.TextPrimary,
            cursorColor = AppColors.Accent
          ),
          shape = AppRadius.ButtonShape,
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .focusRequester(omniboxFocusRequester)
            .focusable()
            .testTag("browser_omnibox_input")
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          AppPrimaryButton(
            text = "بحث جوجل",
            icon = AppIcons.Search,
            onClick = { submitOmnibox(forceGoogleSearch = true) },
            modifier = Modifier.weight(1f),
            testTag = "btn_google_search_submit"
          )

          AppOutlineButton(
            text = "فتح الرابط",
            icon = AppIcons.Globe,
            onClick = { submitOmnibox(forceGoogleSearch = false) },
            modifier = Modifier.weight(1f),
            testTag = "btn_omnibox_go"
          )
        }

        val chipsRowState = rememberLazyListState()
        LazyRow(
          state = chipsRowState,
          modifier = Modifier
            .fillMaxWidth()
            .universalHorizontalMouseScroll(chipsRowState),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          items(googleQuickChips, key = { it }) { chip ->
            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()
            Surface(
              color = if (isFocused) AppColors.SurfaceAlt else AppColors.Background,
              shape = AppRadius.PillShape,
              border = BorderStroke(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) AppColors.Accent else AppColors.Border
              ),
              modifier = Modifier
                .heightIn(min = 38.dp)
                .clip(AppRadius.PillShape)
                .clickable(interactionSource = interactionSource, indication = null) {
                  omniboxInput = chip
                  submitOmnibox(forceGoogleSearch = true)
                }
                .focusable(interactionSource = interactionSource)
            ) {
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
              ) {
                Text(
                  text = chip,
                  color = if (isFocused) AppColors.Accent else AppColors.TextSecondary,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  softWrap = false
                )
              }
            }
          }
        }
      }
    }

    // 2. Quick Web Sites Grid
    item {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Text(
          text = "مواقع سريعة",
          color = AppColors.TextPrimary,
          fontSize = 16.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1
        )

        val columnsPerRow = if (isMobileLayout) 2 else 4
        val rows = quickWebSites.chunked(columnsPerRow)
        rows.forEach { rowSites ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            rowSites.forEach { site ->
              QuickWebTileCard(
                site = site,
                onClick = { onOpenWebUrl(site.url, site.titleArabic) },
                modifier = Modifier.weight(1f)
              )
            }
          }
        }
      }
    }

    // 3. Direct Asser TV Portals Strip
    item {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(AppRadius.CardShape)
          .background(AppColors.Surface)
          .border(1.dp, AppColors.Border, AppRadius.CardShape)
          .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
          ) {
            Icon(
              imageVector = AppIcons.Tv,
              contentDescription = null,
              tint = AppColors.Accent,
              modifier = Modifier.size(20.dp)
            )
            Text(
              text = "بوابات Asser TV",
              color = AppColors.TextPrimary,
              fontSize = 15.5.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }

          AppOutlineButton(
            text = "بحث موحد",
            onClick = onSwitchToAsserTv,
            borderColor = AppColors.Accent,
            contentColor = AppColors.Accent,
            testTag = "btn_hero_switch_assertv"
          )
        }

        val portalsRowState = rememberLazyListState()
        LazyRow(
          state = portalsRowState,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier
            .fillMaxWidth()
            .universalHorizontalMouseScroll(portalsRowState)
        ) {
          items(StreamingPortal.values().filter { it.isEnabled }, key = { it.id }) { portal ->
            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()
            Surface(
              color = if (isFocused) AppColors.SurfaceAlt else AppColors.Background,
              shape = AppRadius.ButtonShape,
              border = BorderStroke(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) AppColors.Accent else AppColors.Border
              ),
              modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(AppRadius.ButtonShape)
                .clickable(interactionSource = interactionSource, indication = null) {
                  onOpenWebUrl(portal.homeUrl, portal.displayNameArabic)
                }
                .focusable(interactionSource = interactionSource)
                .testTag("browser_quick_portal_${portal.id}")
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
              ) {
                Icon(
                  imageVector = AppIcons.Tv,
                  contentDescription = null,
                  tint = if (isFocused) AppColors.Accent else AppColors.TextSecondary,
                  modifier = Modifier.size(18.dp)
                )
                Text(
                  text = portal.displayNameArabic,
                  color = if (isFocused) AppColors.Accent else AppColors.TextPrimary,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  softWrap = false
                )
              }
            }
          }
        }
      }
    }

    // 4. Recent Browsing History & Bookmarks
    if (history.isNotEmpty() || bookmarks.isNotEmpty()) {
      item {
        AppCardContainer {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              text = "آخر الزيارات",
              color = AppColors.TextPrimary,
              fontSize = 15.5.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              AppOutlineButton(
                text = "المفضلة (${bookmarks.size})".toWesternDigits(),
                onClick = onOpenBookmarks
              )
              AppOutlineButton(
                text = "مسح",
                icon = AppIcons.Trash,
                borderColor = AppColors.Border,
                contentColor = AppColors.Danger,
                onClick = { repository.clearHistory() }
              )
            }
          }

          HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

          val recent = history.take(5)
          recent.forEachIndexed { idx, entry ->
            AppListRow(
              icon = AppIcons.Clock,
              title = entry.title.ifBlank { entry.url },
              subtitle = entry.url,
              showDivider = idx < recent.lastIndex,
              onClick = { onOpenWebUrl(entry.url, entry.title) }
            )
          }
        }
      }
    }
  }
}

@Composable
private fun QuickWebTileCard(
  site: QuickWebSite,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  val icon = when (site.id) {
    "surah_kahf" -> Icons.Rounded.MenuBook
    "google" -> AppIcons.Search
    "youtube" -> AppIcons.Play
    else -> AppIcons.Globe
  }
  val iconTint = when {
    isFocused -> AppColors.Accent
    site.id == "surah_kahf" -> Color(0xFF22D3EE)
    else -> AppColors.TextSecondary
  }

  Surface(
    color = if (isFocused) AppColors.SurfaceAlt else AppColors.Surface,
    shape = AppRadius.CardShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = if (isFocused) AppColors.Accent else AppColors.Border
    ),
    modifier = modifier
      .heightIn(min = 56.dp)
      .clip(AppRadius.CardShape)
      .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
      .focusable(interactionSource = interactionSource)
      .testTag("quick_tile_${site.id}")
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
      Icon(
        imageVector = icon,
        contentDescription = site.titleArabic,
        tint = iconTint,
        modifier = Modifier.size(20.dp)
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp)
      ) {
        Text(
          text = site.titleArabic,
          color = if (isFocused) AppColors.Accent else AppColors.TextPrimary,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        Text(
          text = site.titleEnglish,
          color = AppColors.TextSecondary,
          fontSize = 11.5.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
  }
}
