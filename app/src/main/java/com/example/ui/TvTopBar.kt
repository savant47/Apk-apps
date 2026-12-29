package com.example.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppDisplayMode
import com.example.data.SearchHistoryEntry
import com.example.data.TvPreferencesRepository
import com.example.model.SmartOmniboxResolver
import com.example.model.StreamingPortal
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius

@Composable
fun TvTopBar(
  activePortal: StreamingPortal,
  currentUrl: String,
  isGeneralBrowserMode: Boolean = false,
  currentDisplayMode: AppDisplayMode = AppDisplayMode.MOBILE,
  isBarVisible: Boolean,
  loadingProgress: Int,
  pageTitle: String,
  isBookmarked: Boolean,
  onGoToHome: () -> Unit,
  onOpenSubtitles: () -> Unit,
  onSearchDirect: (portal: StreamingPortal, query: String) -> Unit,
  onOmniboxNavigate: (url: String, title: String) -> Unit = { _, _ -> },
  onPortalSelected: (StreamingPortal) -> Unit,
  onHomeClick: () -> Unit,
  onBackClick: () -> Unit,
  onForwardClick: () -> Unit,
  onRefreshClick: () -> Unit,
  onBookmarkClick: () -> Unit,
  onToggleFullscreen: () -> Unit,
  onOpenGuide: () -> Unit,
  onOpenAdBlockSettings: () -> Unit = {},
  onOpenQuality: () -> Unit = {},
  onOpenUpdate: () -> Unit = {},
  onToggleBarVisibility: () -> Unit,
  repository: TvPreferencesRepository? = null,
  modifier: Modifier = Modifier
) {
  var searchQuery by remember { mutableStateOf("") }
  var showSearchHistoryDialog by remember { mutableStateOf(false) }
  val searchHistoryList: List<SearchHistoryEntry> = if (repository != null) {
    repository.searchHistoryFlow.collectAsState().value
  } else {
    emptyList()
  }

  val keyboardController = LocalSoftwareKeyboardController.current
  val focusManager = LocalFocusManager.current
  val configuration = LocalConfiguration.current
  val localContext = androidx.compose.ui.platform.LocalContext.current
  val isMobileLayout = currentDisplayMode == AppDisplayMode.MOBILE || configuration.screenWidthDp < 600

  fun openCurrentUrlExternally() {
    if (currentUrl.startsWith("http", ignoreCase = true)) {
      runCatching {
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(currentUrl)).apply {
          addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        localContext.startActivity(intent)
      }
    }
  }

  val quickSuggestions = listOf(
    "google.com",
    "youtube.com",
    "Silo",
    "Breaking Bad",
    "Game of Thrones",
    "From"
  )

  fun executeGoogleOrUrlOmnibox() {
    val q = searchQuery.trim()
    keyboardController?.hide()
    focusManager.clearFocus()
    if (q.isNotBlank()) {
      repository?.addSearchHistory(q, portal = "google", mediaType = null)
    }
    val resolvedUrl = SmartOmniboxResolver.resolveInputToUrl(q)
    val title = if (q.isBlank()) "Google" else "بحث: $q"
    onOmniboxNavigate(resolvedUrl, title)
  }

  fun executePortalSearch(portal: StreamingPortal) {
    val q = searchQuery.trim().ifBlank { "Silo" }
    keyboardController?.hide()
    focusManager.clearFocus()
    if (searchQuery.trim().isNotBlank()) {
      repository?.addSearchHistory(searchQuery.trim(), portal = portal.id, mediaType = null)
    }
    onSearchDirect(portal, q)
  }

  Column(modifier = modifier.fillMaxWidth()) {
    if (isBarVisible) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .background(AppColors.Background)
          .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        // Row 1: Navigation controls + Omnibox + Search + Bookmark
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
          AppIconButton(
            icon = AppIcons.Home,
            contentDescription = "الرئيسية",
            onClick = onGoToHome,
            testTag = "btn_topbar_home_dashboard"
          )
          AppIconButton(
            icon = AppIcons.ArrowRight,
            contentDescription = "للخلف",
            onClick = onBackClick,
            testTag = "btn_topbar_back"
          )
          if (!isMobileLayout) {
            AppIconButton(
              icon = AppIcons.ArrowLeft,
              contentDescription = "للأمام",
              onClick = onForwardClick,
              testTag = "btn_topbar_forward"
            )
          }
          AppIconButton(
            icon = AppIcons.Refresh,
            contentDescription = "تحديث",
            onClick = onRefreshClick,
            testTag = "btn_topbar_refresh"
          )

          Box(
            modifier = Modifier
              .weight(1f)
              .heightIn(min = 44.dp)
              .clip(AppRadius.ButtonShape)
              .background(AppColors.Surface)
              .border(1.dp, AppColors.Border, AppRadius.ButtonShape)
              .padding(horizontal = 10.dp, vertical = 8.dp)
              .testTag("topbar_search_input"),
            contentAlignment = Alignment.CenterStart
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
              ) {
                if (searchQuery.isEmpty()) {
                  Text(
                    text = pageTitle.ifBlank { "ابحث أو اكتب رابطاً..." },
                    color = AppColors.TextSecondary,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                }
                BasicTextField(
                  value = searchQuery,
                  onValueChange = { searchQuery = it },
                  singleLine = true,
                  textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 14.sp),
                  cursorBrush = SolidColor(AppColors.Accent),
                  keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                  keyboardActions = KeyboardActions(
                    onSearch = {
                      if (isGeneralBrowserMode) executeGoogleOrUrlOmnibox()
                      else executePortalSearch(activePortal)
                    }
                  ),
                  modifier = Modifier.fillMaxWidth()
                )
              }
              if (searchQuery.isNotEmpty()) {
                val clearInteraction = remember { MutableInteractionSource() }
                val isClearFocused by clearInteraction.collectIsFocusedAsState()
                Box(
                  modifier = Modifier
                    .size(28.dp)
                    .clip(AppRadius.ChipShape)
                    .then(
                      if (isClearFocused) Modifier.border(2.dp, AppColors.AccentFocus, AppRadius.ChipShape)
                      else Modifier
                    )
                    .clickable(interactionSource = clearInteraction, indication = null) { searchQuery = "" },
                  contentAlignment = Alignment.Center
                ) {
                  Icon(
                    imageVector = AppIcons.Close,
                    contentDescription = "مسح",
                    tint = if (isClearFocused) AppColors.Accent else AppColors.TextSecondary,
                    modifier = Modifier.size(16.dp)
                  )
                }
              }
            }
          }

          val searchBtnInteraction = remember { MutableInteractionSource() }
          val isSearchBtnFocused by searchBtnInteraction.collectIsFocusedAsState()
          Button(
            onClick = {
              if (isGeneralBrowserMode) executeGoogleOrUrlOmnibox()
              else executePortalSearch(activePortal)
            },
            interactionSource = searchBtnInteraction,
            colors = ButtonDefaults.buttonColors(
              containerColor = AppColors.Accent,
              contentColor = AppColors.OnAccent
            ),
            border = if (isSearchBtnFocused) BorderStroke(2.dp, AppColors.TextPrimary) else null,
            shape = AppRadius.ButtonShape,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
              .heightIn(min = 44.dp)
              .testTag("topbar_btn_search_google")
          ) {
            Icon(
              imageVector = AppIcons.Search,
              contentDescription = "بحث",
              modifier = Modifier.size(18.dp),
              tint = AppColors.OnAccent
            )
          }

          if (repository != null) {
            val topHistInteraction = remember { MutableInteractionSource() }
            val isTopHistFocused by topHistInteraction.collectIsFocusedAsState()
            Surface(
              onClick = { showSearchHistoryDialog = true },
              interactionSource = topHistInteraction,
              color = if (isTopHistFocused) AppColors.AccentSubtle else AppColors.SurfaceAlt,
              shape = AppRadius.ButtonShape,
              border = BorderStroke(
                width = if (isTopHistFocused) 2.dp else 1.dp,
                color = if (isTopHistFocused) AppColors.AccentFocus else AppColors.Border
              ),
              modifier = Modifier
                .size(44.dp)
                .testTag("topbar_btn_search_history")
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = AppIcons.History,
                  contentDescription = "سجل البحث",
                  tint = AppColors.Accent,
                  modifier = Modifier.size(18.dp)
                )
              }
            }
          }

          AppIconButton(
            icon = AppIcons.Bookmark,
            contentDescription = "إضافة للمفضلة",
            isActive = isBookmarked,
            onClick = onBookmarkClick,
            testTag = "btn_topbar_bookmark"
          )
        }

        // Row 2: Flat horizontal tools & portal chips
        LazyRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          item {
            TopBarToolPill(
              label = "جوجل",
              icon = AppIcons.Globe,
              isActive = isGeneralBrowserMode,
              onClick = { executeGoogleOrUrlOmnibox() }
            )
          }

          items(StreamingPortal.values().filter { it.isEnabled }, key = { it.id }) { portal ->
            TopBarToolPill(
              label = portal.displayNameArabic,
              icon = AppIcons.Tv,
              isActive = !isGeneralBrowserMode && activePortal == portal,
              onClick = { executePortalSearch(portal) },
              testTag = "topbar_btn_search_${portal.id}"
            )
          }

          item {
            TopBarToolPill(
              label = "الحماية",
              icon = AppIcons.Shield,
              onClick = onOpenAdBlockSettings,
              testTag = "btn_topbar_adblock"
            )
          }
          item {
            TopBarToolPill(
              label = "الترجمة",
              icon = AppIcons.Subtitles,
              onClick = onOpenSubtitles,
              testTag = "btn_topbar_subtitles"
            )
          }
          item {
            TopBarToolPill(
              label = "الجودة",
              icon = AppIcons.Sliders,
              onClick = onOpenQuality,
              testTag = "btn_topbar_quality"
            )
          }
          item {
            TopBarToolPill(
              label = "تكبير",
              icon = AppIcons.Maximize,
              onClick = onToggleFullscreen,
              testTag = "btn_topbar_fullscreen"
            )
          }
          if (!isMobileLayout) {
            items(quickSuggestions, key = { it }) { suggestion ->
              TopBarToolPill(
                label = suggestion,
                icon = AppIcons.Search,
                onClick = {
                  searchQuery = suggestion
                  if (suggestion.contains(".")) executeGoogleOrUrlOmnibox()
                  else executePortalSearch(activePortal)
                }
              )
            }
          }
        }
      }
      HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
    }

    if (loadingProgress in 1..99) {
      LinearProgressIndicator(
        progress = { loadingProgress / 100f },
        modifier = Modifier
          .fillMaxWidth()
          .height(2.dp),
        color = AppColors.Accent,
        trackColor = AppColors.Surface
      )
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .padding(end = 14.dp),
      contentAlignment = Alignment.TopEnd
    ) {
      val toggleBarInteraction = remember { MutableInteractionSource() }
      val isToggleBarFocused by toggleBarInteraction.collectIsFocusedAsState()
      Surface(
        onClick = onToggleBarVisibility,
        interactionSource = toggleBarInteraction,
        shape = RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp),
        color = if (isToggleBarFocused) AppColors.AccentSubtle else AppColors.Surface,
        border = BorderStroke(
          width = if (isToggleBarFocused) 2.dp else 1.dp,
          color = if (isToggleBarFocused) AppColors.AccentFocus else AppColors.Border
        )
      ) {
        Icon(
          imageVector = if (isBarVisible) AppIcons.ChevronUp else AppIcons.ChevronDown,
          contentDescription = if (isBarVisible) "إخفاء الشريط العلوي" else "إظهار الشريط العلوي",
          tint = if (isToggleBarFocused) AppColors.Accent else AppColors.TextSecondary,
          modifier = Modifier
            .size(26.dp)
            .padding(4.dp)
        )
      }
    }
  }

  if (showSearchHistoryDialog && repository != null) {
    SearchHistoryDialog(
      history = searchHistoryList,
      onSelectQuery = { q ->
        showSearchHistoryDialog = false
        searchQuery = q
        if (isGeneralBrowserMode) executeGoogleOrUrlOmnibox()
        else executePortalSearch(activePortal)
      },
      onDeleteQuery = { q -> repository.deleteSearchHistoryEntry(q) },
      onClearAll = { repository.clearSearchHistory() },
      onDismiss = { showSearchHistoryDialog = false }
    )
  }
}

@Composable
private fun TopBarToolPill(
  label: String,
  icon: ImageVector,
  isActive: Boolean = false,
  onClick: () -> Unit,
  testTag: String = ""
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  Surface(
    onClick = onClick,
    interactionSource = interactionSource,
    color = if (isFocused) AppColors.SurfaceAlt else AppColors.Surface,
    shape = AppRadius.ButtonShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = if (isFocused || isActive) AppColors.Accent else AppColors.Border
    ),
    modifier = Modifier
      .heightIn(min = 38.dp)
      .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = if (isFocused || isActive) AppColors.Accent else AppColors.TextSecondary,
        modifier = Modifier.size(16.dp)
      )
      Text(
        text = label,
        color = if (isFocused || isActive) AppColors.Accent else AppColors.TextPrimary,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false
      )
    }
  }
}
