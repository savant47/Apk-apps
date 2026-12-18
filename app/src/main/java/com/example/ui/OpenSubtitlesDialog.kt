package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SearchAndSubtitlesService
import com.example.model.SubtitleEdgeStyle
import com.example.model.SubtitleItem
import com.example.model.SubtitleSourceFilter
import com.example.model.SubtitleStyleConfig
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OpenSubtitlesDialog(
  initialQuery: String,
  onDismiss: () -> Unit,
  onApplySubtitle: (SubtitleItem) -> Unit,
  service: SearchAndSubtitlesService,
  seasonNumber: Int? = null,
  episodeNumber: Int? = null,
  embedUrlHint: String = "",
  refererUrlHint: String = "",
  subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
  onUpdateSubtitleStyle: (SubtitleStyleConfig) -> Unit = {},
  activeSubtitle: SubtitleItem? = null,
  onClearSubtitle: () -> Unit = {},
  clearSubtitleOnEpisodeChange: Boolean = true,
  onToggleClearSubtitleOnEpisodeChange: ((Boolean) -> Unit)? = null
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val keyboardController = LocalSoftwareKeyboardController.current

  var searchQuery by remember(initialQuery) { mutableStateOf(initialQuery) }
  var selectedLang by remember { mutableStateOf("ar") }
  var selectedSource by remember { mutableStateOf(SubtitleSourceFilter.ALL) }
  var subtitles by remember { mutableStateOf<List<SubtitleItem>>(emptyList()) }
  var isLoading by remember { mutableStateOf(false) }
  var hasSearchedOnce by remember { mutableStateOf(false) }
  var downloadingSubId by remember { mutableStateOf<String?>(null) }
  var selectedDialogTab by remember { mutableIntStateOf(0) }

  var activeSearchJob by remember { mutableStateOf<Job?>(null) }
  var activeDownloadJob by remember { mutableStateOf<Job?>(null) }

  val searchInputFocusRequester = remember { FocusRequester() }
  val searchBtnFocusRequester = remember { FocusRequester() }
  val firstResultFocusRequester = remember { FocusRequester() }
  val backFocusRequester = remember { FocusRequester() }

  val languages = remember {
    listOf(
      "ar" to "العربية",
      "en" to "English",
      "tr" to "Türkçe",
      "fr" to "Français"
    )
  }

  fun cancelPendingJobs() {
    activeSearchJob?.cancel()
    activeSearchJob = null
    activeDownloadJob?.cancel()
    activeDownloadJob = null
  }

  fun triggerSearch() {
    val q = searchQuery.trim()
    if (q.isBlank()) return
    keyboardController?.hide()
    activeSearchJob?.cancel()
    activeSearchJob = scope.launch {
      isLoading = true
      hasSearchedOnce = true
      try {
        val useExplicitEpisode = q.equals(initialQuery.trim(), ignoreCase = true)
        subtitles = service.searchAllSubtitles(
          query = q,
          languageCode = selectedLang,
          sourceFilter = selectedSource,
          explicitSeason = if (useExplicitEpisode) seasonNumber else null,
          explicitEpisode = if (useExplicitEpisode) episodeNumber else null
        )
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        subtitles = emptyList()
      } finally {
        isLoading = false
      }
    }
  }

  fun downloadAndApplySubtitle(sub: SubtitleItem) {
    if (downloadingSubId != null) return
    activeDownloadJob?.cancel()
    activeDownloadJob = scope.launch {
      downloadingSubId = sub.id
      try {
        val resolved = service.resolveAndParseSubtitleItem(context, sub)
        downloadingSubId = null
        if (resolved.parsedCues.isEmpty() && resolved.localFileUri.isBlank()) {
          SafeToast.show(context, "تعذر تحميل ملف الترجمة، جرّب نتيجة أخرى")
        } else {
          onApplySubtitle(resolved)
        }
      } catch (ce: CancellationException) {
        downloadingSubId = null
        throw ce
      } catch (_: Exception) {
        downloadingSubId = null
        SafeToast.show(context, "حدث خطأ أثناء تحميل الترجمة")
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose { cancelPendingJobs() }
  }

  BackHandler {
    cancelPendingJobs()
    onDismiss()
  }

  LaunchedEffect(selectedLang, selectedSource) {
    if (searchQuery.isNotBlank()) {
      triggerSearch()
    }
  }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    TvOverlayFocusTrap(
      initialFocusRequester = searchBtnFocusRequester,
      fallbackFocusRequester = backFocusRequester,
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .testTag("subtitles_screen")
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 720.dp)
          .align(Alignment.TopCenter)
      ) {
        // Compact one-line title + close button header
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("subtitles_header"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          AppIconButton(
            icon = AppIcons.Close,
            contentDescription = "إغلاق",
            onClick = {
              cancelPendingJobs()
              onDismiss()
            },
            modifier = Modifier.focusRequester(backFocusRequester),
            testTag = "subtitles_header_back"
          )
          Text(
            text = if (activeSubtitle != null) {
              "الترجمة (CC) • ${activeSubtitle.releaseName}".toWesternDigits()
            } else {
              "الترجمة (CC)"
            },
            color = AppColors.TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
          )
          if (activeSubtitle != null) {
            AppOutlineButton(
              text = "إيقاف",
              borderColor = AppColors.Danger,
              contentColor = AppColors.Danger,
              onClick = {
                cancelPendingJobs()
                onClearSubtitle()
                SafeToast.show(context, "تم إيقاف الترجمة")
              },
              testTag = "btn_clear_active_subtitle"
            )
          }
        }

        var isInputFocused by remember { mutableStateOf(false) }

        // Single vertically scrollable LazyColumn containing tabs, source chips, search field, language chips, and results
        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .testTag("subtitles_unified_lazy_column"),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          item(key = "subtitles_tab_switcher") {
            AppSegmentedSwitch(
              options = listOf("البحث", "المظهر"),
              selectedIndex = selectedDialogTab,
              onSelect = { selectedDialogTab = it },
              testTagPrefix = "tab_subtitle"
            )
          }

          if (selectedDialogTab == 1) {
            if (onToggleClearSubtitleOnEpisodeChange != null) {
              item(key = "subtitles_episode_clear_option") {
                AppCardContainer(
                  borderColor = if (clearSubtitleOnEpisodeChange) AppColors.Accent else AppColors.Border
                ) {
                  AppListRow(
                    icon = AppIcons.Subtitles,
                    title = "إلغاء الترجمة عند الانتقال للحلقة التالية",
                    subtitle = if (clearSubtitleOnEpisodeChange) {
                      "تُمسح ترجمة الحلقة السابقة تلقائياً لاختيار ترجمة جديدة يدوياً"
                    } else {
                      "تبقى الترجمة المحمّلة نشطة عند الانتقال للحلقة التالية"
                    },
                    checked = clearSubtitleOnEpisodeChange,
                    onCheckedChange = onToggleClearSubtitleOnEpisodeChange,
                    showDivider = false,
                    testTag = "subtitles_toggle_clear_on_episode_change"
                  )
                }
              }
            }
            item(key = "subtitles_appearance_settings") {
              SubtitleAppearanceSettingsContent(
                style = subtitleStyle,
                onStyleChange = onUpdateSubtitleStyle,
                scrollable = false
              )
            }
          } else {
            // Source Filter Pills
            item(key = "subtitles_source_chips") {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                SubtitleSourceFilter.values().forEach { filter ->
                  TvSubtitleSelectablePill(
                    label = filter.labelAr,
                    isSelected = selectedSource == filter,
                    onClick = { selectedSource = filter },
                    modifier = Modifier.testTag("sub_source_${filter.name}")
                  )
                }
              }
            }

            // Search Input & Button
            item(key = "subtitles_search_row") {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                OutlinedTextField(
                  value = searchQuery,
                  onValueChange = { searchQuery = it },
                  placeholder = {
                    Text(
                      "اسم الفيلم أو المسلسل...",
                      color = AppColors.TextSecondary,
                      fontSize = 14.sp,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis
                    )
                  },
                  textStyle = TextStyle(fontSize = 15.sp, color = AppColors.TextPrimary, fontWeight = FontWeight.SemiBold),
                  singleLine = true,
                  leadingIcon = {
                    Icon(
                      AppIcons.Search,
                      contentDescription = null,
                      tint = if (isInputFocused) AppColors.Accent else AppColors.TextSecondary,
                      modifier = Modifier.size(18.dp)
                    )
                  },
                  colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = AppColors.TextPrimary,
                    unfocusedTextColor = AppColors.TextPrimary,
                    focusedContainerColor = AppColors.Surface,
                    unfocusedContainerColor = AppColors.Surface,
                    focusedBorderColor = AppColors.Accent,
                    unfocusedBorderColor = AppColors.Border,
                    cursorColor = AppColors.Accent
                  ),
                  shape = AppRadius.ButtonShape,
                  keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                  keyboardActions = KeyboardActions(
                    onSearch = {
                      keyboardController?.hide()
                      triggerSearch()
                    }
                  ),
                  modifier = Modifier
                    .weight(1f)
                    .focusRequester(searchInputFocusRequester)
                    .onFocusChanged { isInputFocused = it.isFocused }
                    .onPreviewKeyEvent { keyEvent ->
                      if (keyEvent.type == KeyEventType.KeyUp &&
                        (keyEvent.key == Key.DirectionCenter || keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)
                      ) {
                        keyboardController?.show()
                      }
                      false
                    }
                    .testTag("subtitles_search_input")
                )

                AppPrimaryButton(
                  text = "بحث",
                  icon = AppIcons.Search,
                  onClick = { triggerSearch() },
                  modifier = Modifier
                    .height(52.dp)
                    .focusRequester(searchBtnFocusRequester),
                  testTag = "subtitles_search_btn"
                )
              }
            }

            // Language Chips
            item(key = "subtitles_language_chips") {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  text = "اللغة:",
                  color = AppColors.TextSecondary,
                  fontSize = 13.5.sp,
                  fontWeight = FontWeight.SemiBold
                )
                languages.forEach { (code, label) ->
                  TvSubtitleSelectablePill(
                    label = label,
                    isSelected = selectedLang == code,
                    onClick = { selectedLang = code },
                    modifier = Modifier.testTag("sub_lang_$code")
                  )
                }
              }
            }

            // Results List inside the same LazyColumn
            if (isLoading) {
              item(key = "subtitles_loading_state") {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                  contentAlignment = Alignment.Center
                ) {
                  AppStatusState(
                    message = "جاري البحث عن الترجمة...",
                    isLoading = true
                  )
                }
              }
            } else if (subtitles.isEmpty()) {
              item(key = "subtitles_empty_state") {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                  contentAlignment = Alignment.Center
                ) {
                  AppStatusState(
                    message = if (hasSearchedOnce) {
                      "لا توجد نتائج — جرّب اسماً آخر"
                    } else {
                      "اكتب الاسم بالإنجليزية واضغط بحث"
                    },
                    icon = AppIcons.Subtitles
                  )
                }
              }
            } else {
              itemsIndexed(subtitles, key = { _, item -> item.id }) { index, sub ->
                val isDownloadingThis = downloadingSubId == sub.id
                val isCurrentlyActive = activeSubtitle?.id == sub.id
                val itemInteraction = remember { MutableInteractionSource() }
                val isItemFocused by itemInteraction.collectIsFocusedAsState()
                val itemBringIntoView = remember { BringIntoViewRequester() }

                LaunchedEffect(isItemFocused) {
                  if (isItemFocused) itemBringIntoView.bringIntoView()
                }

                Surface(
                  onClick = { downloadAndApplySubtitle(sub) },
                  enabled = downloadingSubId == null,
                  interactionSource = itemInteraction,
                  modifier = Modifier
                    .fillMaxWidth()
                    .bringIntoViewRequester(itemBringIntoView)
                    .then(
                      if (index == 0) Modifier.focusRequester(firstResultFocusRequester)
                      else Modifier
                    )
                    .testTag("subtitle_item_${sub.id}"),
                  shape = AppRadius.CardShape,
                  color = when {
                    isItemFocused -> AppColors.SurfaceAlt
                    isCurrentlyActive -> AppColors.AccentSubtle
                    else -> AppColors.Surface
                  },
                  border = BorderStroke(
                    width = if (isItemFocused) 2.dp else 1.dp,
                    color = when {
                      isItemFocused -> AppColors.Accent
                      isCurrentlyActive -> AppColors.Success
                      else -> AppColors.Border
                    }
                  )
                ) {
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 58.dp)
                      .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                      Text(
                        text = sub.releaseName.toWesternDigits(),
                        color = AppColors.TextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                      )
                      Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                      ) {
                        Surface(
                          color = AppColors.SurfaceAlt,
                          shape = AppRadius.ChipShape,
                          border = BorderStroke(1.dp, AppColors.Border)
                        ) {
                          Text(
                            text = sub.sourceSite,
                            color = AppColors.Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                          )
                        }
                        Text(
                          text = "${sub.languageName} · ${sub.format.uppercase()} · ${sub.rating}".toWesternDigits(),
                          color = AppColors.TextSecondary,
                          fontSize = 12.sp
                        )
                      }
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Surface(
                      color = when {
                        isDownloadingThis -> AppColors.Accent
                        isCurrentlyActive -> AppColors.Success
                        else -> AppColors.SurfaceAlt
                      },
                      shape = AppRadius.ButtonShape,
                      border = BorderStroke(
                        1.dp,
                        when {
                          isDownloadingThis -> AppColors.Accent
                          isCurrentlyActive -> AppColors.Success
                          else -> AppColors.Accent
                        }
                      )
                    ) {
                      Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                      ) {
                        if (isDownloadingThis) {
                          CircularProgressIndicator(
                            color = AppColors.OnAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(15.dp)
                          )
                          Text(
                            text = "تحميل...",
                            color = AppColors.OnAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                          )
                        } else {
                          Icon(
                            imageVector = if (isCurrentlyActive) AppIcons.Check else AppIcons.Download,
                            contentDescription = null,
                            tint = if (isCurrentlyActive) AppColors.OnAccent else AppColors.Accent,
                            modifier = Modifier.size(16.dp)
                          )
                          Text(
                            text = if (isCurrentlyActive) "مفعلة" else "تفعيل",
                            color = if (isCurrentlyActive) AppColors.OnAccent else AppColors.Accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                          )
                        }
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvSubtitleSelectablePill(
  label: String,
  isSelected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val interaction = remember { MutableInteractionSource() }
  val isFocused by interaction.collectIsFocusedAsState()
  val bringIntoViewRequester = remember { BringIntoViewRequester() }

  LaunchedEffect(isFocused) {
    if (isFocused) bringIntoViewRequester.bringIntoView()
  }

  Surface(
    onClick = onClick,
    interactionSource = interaction,
    color = if (isSelected) AppColors.Accent else AppColors.Surface,
    shape = AppRadius.ButtonShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = when {
        isFocused -> AppColors.Accent
        isSelected -> AppColors.Accent
        else -> AppColors.Border
      }
    ),
    modifier = modifier
      .heightIn(min = 44.dp)
      .bringIntoViewRequester(bringIntoViewRequester)
  ) {
    Box(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
      contentAlignment = Alignment.Center
    ) {
      Text(
        text = label.toWesternDigits(),
        color = if (isSelected) AppColors.OnAccent else AppColors.TextPrimary,
        fontSize = 13.5.sp,
        fontWeight = if (isSelected || isFocused) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1,
        softWrap = false
      )
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SubtitleAppearanceSettingsContent(
  style: SubtitleStyleConfig,
  onStyleChange: (SubtitleStyleConfig) -> Unit,
  modifier: Modifier = Modifier,
  scrollable: Boolean = true
) {
  // Intentional user-selectable subtitle text color swatches
  val textColors = remember {
    listOf(
      0xFFFFD700L to "أصفر",
      0xFFFFFFFFL to "أبيض",
      0xFF22D3EEL to "سماوي",
      0xFF3DD68CL to "أخضر",
      0xFFFB923CL to "برتقالي"
    )
  }

  val backgroundColors = remember {
    listOf(
      0xBF000000L to "أسود 75%",
      0xF2000000L to "أسود 95%",
      0x73000000L to "أسود 45%",
      0xCC0A0F14L to "داكن",
      0x00000000L to "شفاف"
    )
  }

  val fontSizes = remember {
    listOf(
      20f to "20",
      24f to "24",
      28f to "28",
      32f to "32",
      36f to "36",
      42f to "42",
      48f to "48",
      54f to "54",
      60f to "60"
    )
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // 1. Live Subtitle Preview Card
    val baseDensity = LocalDensity.current
    val unboostedPreviewDensity = remember(baseDensity.density) {
      Density(density = baseDensity.density, fontScale = 1f)
    }
    AppCardContainer(borderColor = AppColors.Accent) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 100.dp)
          .padding(14.dp),
        contentAlignment = Alignment.Center
      ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text(
            text = "معاينة (${style.fontSizeSp.toInt()}sp)".toWesternDigits(),
            color = AppColors.TextSecondary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium
          )
          Spacer(modifier = Modifier.height(8.dp))
          CompositionLocalProvider(LocalDensity provides unboostedPreviewDensity) {
            Box(
              modifier = Modifier
                .background(
                  color = Color(style.backgroundColorArgb),
                  shape = AppRadius.ButtonShape
                )
                .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
              val previewShadow = when (style.edgeStyle) {
                SubtitleEdgeStyle.DROP_SHADOW -> Shadow(
                  color = Color.Black,
                  offset = Offset(2.5f, 2.5f),
                  blurRadius = 8f
                )
                SubtitleEdgeStyle.OUTLINE -> Shadow(
                  color = Color.Black,
                  offset = Offset(0f, 0f),
                  blurRadius = 14f
                )
                SubtitleEdgeStyle.NONE -> Shadow.None
              }
              Text(
                text = "معاينة ترجمة Asser TV",
                color = Color(style.textColorArgb),
                fontSize = style.fontSizeSp.coerceIn(14f, 60f).sp,
                lineHeight = (style.fontSizeSp.coerceIn(14f, 60f) * 1.32f).sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                style = TextStyle(shadow = previewShadow)
              )
            }
          }
        }
      }
    }

    // 2. Font Color Selection
    Text("لون الخط", color = AppColors.TextSecondary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      textColors.forEach { (argb, label) ->
        val isSelected = style.textColorArgb == argb
        val interaction = remember { MutableInteractionSource() }
        val isFocused by interaction.collectIsFocusedAsState()
        val bringIntoView = remember { BringIntoViewRequester() }
        LaunchedEffect(isFocused) {
          if (isFocused) bringIntoView.bringIntoView()
        }
        Surface(
          onClick = { onStyleChange(style.copy(textColorArgb = argb)) },
          interactionSource = interaction,
          color = if (isSelected) AppColors.SurfaceAlt else AppColors.Surface,
          shape = AppRadius.ButtonShape,
          border = BorderStroke(
            width = if (isFocused) 2.dp else 1.dp,
            color = when {
              isFocused -> AppColors.Accent
              isSelected -> AppColors.Accent
              else -> AppColors.Border
            }
          ),
          modifier = Modifier
            .heightIn(min = 44.dp)
            .bringIntoViewRequester(bringIntoView)
            .testTag("sub_text_color_$argb")
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Box(
              modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(Color(argb))
                .border(1.dp, AppColors.Border, CircleShape)
            )
            Text(
              text = label,
              color = if (isSelected) AppColors.Accent else AppColors.TextPrimary,
              fontSize = 13.5.sp,
              fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
              maxLines = 1,
              softWrap = false
            )
          }
        }
      }
    }

    // 3. Background Color
    Text("الخلفية", color = AppColors.TextSecondary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      backgroundColors.forEach { (argb, label) ->
        TvSubtitleSelectablePill(
          label = label,
          isSelected = style.backgroundColorArgb == argb,
          onClick = { onStyleChange(style.copy(backgroundColorArgb = argb)) },
          modifier = Modifier.testTag("sub_bg_color_$argb")
        )
      }
    }

    // 4. Font Size
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      Text("حجم الخط", color = AppColors.TextSecondary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
      TvBadge(text = "${style.fontSizeSp.toInt()}sp", color = AppColors.Accent)
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      AppIconButton(
        icon = AppIcons.Minus,
        contentDescription = "تصغير حجم الخط",
        onClick = {
          onStyleChange(style.copy(fontSizeSp = (style.fontSizeSp - 2f).coerceIn(16f, 60f)))
        },
        testTag = "sub_font_size_dec"
      )

      val subSliderInteraction = remember { MutableInteractionSource() }
      val isSubSliderFocused by subSliderInteraction.collectIsFocusedAsState()
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 44.dp)
          .clip(AppRadius.ButtonShape)
          .background(if (isSubSliderFocused) AppColors.SurfaceAlt else Color.Transparent)
          .then(
            if (isSubSliderFocused) Modifier.border(2.dp, AppColors.AccentFocus, AppRadius.ButtonShape)
            else Modifier
          )
          .onPreviewKeyEvent { keyEvent ->
            if (keyEvent.type == KeyEventType.KeyDown) {
              when (keyEvent.key) {
                Key.DirectionLeft -> {
                  onStyleChange(style.copy(fontSizeSp = (style.fontSizeSp - 2f).coerceIn(16f, 60f)))
                  return@onPreviewKeyEvent true
                }
                Key.DirectionRight -> {
                  onStyleChange(style.copy(fontSizeSp = (style.fontSizeSp + 2f).coerceIn(16f, 60f)))
                  return@onPreviewKeyEvent true
                }
                else -> Unit
              }
            }
            false
          }
          .focusable(interactionSource = subSliderInteraction)
      ) {
        Slider(
          value = style.fontSizeSp.coerceIn(16f, 60f),
          onValueChange = { raw ->
            val stepped = (Math.round(raw / 2f) * 2f).coerceIn(16f, 60f)
            onStyleChange(style.copy(fontSizeSp = stepped))
          },
          valueRange = 16f..60f,
          steps = 21,
          colors = SliderDefaults.colors(
            thumbColor = AppColors.Accent,
            activeTrackColor = AppColors.Accent,
            inactiveTrackColor = AppColors.Border
          ),
          modifier = Modifier
            .fillMaxWidth()
            .focusProperties { canFocus = false }
            .testTag("sub_font_size_slider")
        )
      }

      AppIconButton(
        icon = AppIcons.Plus,
        contentDescription = "تكبير حجم الخط",
        onClick = {
          onStyleChange(style.copy(fontSizeSp = (style.fontSizeSp + 2f).coerceIn(16f, 60f)))
        },
        testTag = "sub_font_size_inc"
      )
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      fontSizes.forEach { (sizeSp, label) ->
        TvSubtitleSelectablePill(
          label = label,
          isSelected = style.fontSizeSp.toInt() == sizeSp.toInt(),
          onClick = { onStyleChange(style.copy(fontSizeSp = sizeSp)) },
          modifier = Modifier.testTag("sub_font_size_${sizeSp.toInt()}")
        )
      }
    }

    // 5. Edge Style
    Text("الحواف والظل", color = AppColors.TextSecondary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      SubtitleEdgeStyle.values().forEach { edge ->
        TvSubtitleSelectablePill(
          label = edge.labelAr,
          isSelected = style.edgeStyle == edge,
          onClick = { onStyleChange(style.copy(edgeStyle = edge)) },
          modifier = Modifier.testTag("sub_edge_style_${edge.id}")
        )
      }
    }

    // 6. Vertical Position
    val verticalPositions = remember {
      listOf(16 to "أسفل", 28 to "افتراضي", 52 to "متوسط", 80 to "مرتفع", 110 to "أعلى")
    }
    Text("الموضع", color = AppColors.TextSecondary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      verticalPositions.forEach { (offsetDp, label) ->
        TvSubtitleSelectablePill(
          label = label,
          isSelected = style.bottomOffsetDp == offsetDp,
          onClick = { onStyleChange(style.copy(bottomOffsetDp = offsetDp)) },
          modifier = Modifier.testTag("sub_pos_$offsetDp")
        )
      }
    }

    // 7. Sync Offset
    val syncSec = style.syncOffsetMs / 1000.0
    Text(
      text = "التزامن (${if (syncSec >= 0) "+$syncSec" else "$syncSec"}ث)".toWesternDigits(),
      color = AppColors.TextSecondary,
      fontSize = 13.5.sp,
      fontWeight = FontWeight.Bold
    )
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      val syncButtons = remember {
        listOf(-2000L to "-2ث", -500L to "-0.5ث", 0L to "0ث", 500L to "+0.5ث", 2000L to "+2ث")
      }
      syncButtons.forEach { (deltaMs, label) ->
        val isReset = deltaMs == 0L
        TvSubtitleSelectablePill(
          label = label,
          isSelected = isReset && style.syncOffsetMs == 0L,
          onClick = {
            val nextOffset = if (isReset) 0L else (style.syncOffsetMs + deltaMs)
            onStyleChange(style.copy(syncOffsetMs = nextOffset))
          },
          modifier = Modifier.testTag("sub_sync_${deltaMs}")
        )
      }
    }

    Spacer(modifier = Modifier.height(12.dp))
  }
}
