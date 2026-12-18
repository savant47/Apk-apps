package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.TvPreferencesRepository
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

@Composable
fun AdBlockSettingsDialog(
  repository: TvPreferencesRepository,
  onDismiss: () -> Unit,
  onSettingsChanged: () -> Unit = {}
) {
  val context = LocalContext.current
  val isAdBlockEnabled by repository.adBlockEnabledFlow.collectAsState()
  var isStrictPopupBlocker by remember { mutableStateOf(repository.isStrictPopupBlockerEnabled()) }
  var isStrictIframeSandbox by remember { mutableStateOf(repository.isStrictIframeSandboxEnabled()) }
  var isAdGuardDnsEnabled by remember { mutableStateOf(repository.isAdGuardDnsEnabled()) }
  val blockedAdsCount by repository.blockedAdsCountFlow.collectAsState()
  val adBlockDomains by repository.adBlockDomainsFlow.collectAsState()
  var newDomainInput by remember { mutableStateOf("") }
  var showDomainList by remember { mutableStateOf(false) }

  val adguardDnsHost = "dns.adguard-dns.com"

  val fieldColors = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AppColors.Accent,
    unfocusedBorderColor = AppColors.Border,
    focusedTextColor = AppColors.TextPrimary,
    unfocusedTextColor = AppColors.TextPrimary,
    focusedContainerColor = AppColors.Background,
    unfocusedContainerColor = AppColors.Background,
    focusedLabelColor = AppColors.Accent,
    unfocusedLabelColor = AppColors.TextSecondary,
    cursorColor = AppColors.Accent
  )

  val firstToggleFocusRequester = remember { FocusRequester() }

  AppBottomSheetContainer(
    title = "مانع الإعلانات والحماية",
    subtitle = "حظر الإعلانات والنوافذ المنبثقة والروابط الخارجية",
    initialFocusRequester = firstToggleFocusRequester,
    onDismiss = onDismiss,
    testTag = "dialog_adblock_settings"
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 520.dp)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      // Status Banner
      Surface(
        color = AppColors.SurfaceAlt,
        shape = AppRadius.CardShape,
        border = BorderStroke(
          1.dp,
          if (isAdBlockEnabled && isStrictPopupBlocker) AppColors.Success else AppColors.Border
        ),
        modifier = Modifier.fillMaxWidth()
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          Icon(
            imageVector = if (isAdBlockEnabled && isStrictPopupBlocker) AppIcons.Shield else AppIcons.Info,
            contentDescription = null,
            tint = if (isAdBlockEnabled && isStrictPopupBlocker) AppColors.Success else AppColors.TextSecondary,
            modifier = Modifier.size(22.dp)
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = if (isAdBlockEnabled && isStrictPopupBlocker) "الحماية مفعّلة بالكامل" else if (isAdBlockEnabled) "الحماية جزئية" else "حظر الإعلانات متوقف",
              color = AppColors.TextPrimary,
              fontSize = 15.sp,
              fontWeight = FontWeight.Bold
            )
            Text(
              text = "تم حجب $blockedAdsCount إعلان ونافذة منبثقة".toWesternDigits(),
              color = AppColors.Accent,
              fontSize = 13.sp,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.testTag("txt_blocked_ads_count")
            )
          }
          if (blockedAdsCount > 0) {
            AppOutlineButton(
              text = "تصفير",
              onClick = { repository.resetBlockedAdsCount() },
              testTag = "btn_reset_blocked_ads_count"
            )
          }
        }
      }

      // Protection Toggles
      AppCardContainer {
        AppListRow(
          icon = AppIcons.Shield,
          title = "حظر الإعلانات",
          subtitle = "تفعيل الحظر التام لإعلانات البث والمباريات (مفعّل افتراضياً)",
          checked = isAdBlockEnabled,
          onCheckedChange = { checked ->
            repository.setAdBlockEnabled(checked)
            onSettingsChanged()
          },
          modifier = Modifier.focusRequester(firstToggleFocusRequester),
          testTag = "switch_master_adblock"
        )
        AppListRow(
          icon = AppIcons.Lock,
          title = "حظر النوافذ المنبثقة",
          subtitle = "منع الإعلانات والتحويلات التلقائية والروابط الخارجية",
          checked = isStrictPopupBlocker,
          onCheckedChange = { checked ->
            isStrictPopupBlocker = checked
            repository.setStrictPopupBlockerEnabled(checked)
            onSettingsChanged()
          },
          testTag = "switch_strict_popup"
        )
        AppListRow(
          icon = AppIcons.Lock,
          title = "Strict Iframe Sandbox",
          subtitle = "حظر اختطاف النقرات والبوب-أب داخل المشغل",
          checked = isStrictIframeSandbox,
          onCheckedChange = { checked ->
            isStrictIframeSandbox = checked
            repository.setStrictIframeSandboxEnabled(checked)
            onSettingsChanged()
          },
          testTag = "switch_strict_iframe_sandbox"
        )
        AppListRow(
          icon = AppIcons.Globe,
          title = "فلتر AdGuard",
          subtitle = "حظر شبكات الإعلانات والمتتبعات",
          checked = isAdGuardDnsEnabled,
          onCheckedChange = { checked ->
            isAdGuardDnsEnabled = checked
            repository.setAdGuardDnsEnabled(checked)
            onSettingsChanged()
          },
          showDivider = false,
          testTag = "switch_adguard_filter"
        )
      }

      // Editable Ad Domains Blocklist
      AppCardContainer {
        AppListRow(
          icon = AppIcons.Sliders,
          title = "قائمة النطاقات المحظورة (${adBlockDomains.size})".toWesternDigits(),
          subtitle = if (showDomainList) "اضغط لإخفاء القائمة" else "تعديل وإضافة نطاقات إعلانات جديدة",
          isActive = showDomainList,
          showDivider = showDomainList,
          onClick = { showDomainList = !showDomainList },
          testTag = "row_toggle_adblock_domains"
        )

        if (showDomainList) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                  value = newDomainInput,
                  onValueChange = { newDomainInput = it },
                  label = { Text("ad-domain.com", fontSize = 12.5.sp) },
                  singleLine = true,
                  colors = fieldColors,
                  shape = AppRadius.ButtonShape,
                  modifier = Modifier
                    .weight(1f)
                    .testTag("input_adblock_domain")
                )
              }
              AppPrimaryButton(
                text = "إضافة",
                icon = AppIcons.Plus,
                onClick = {
                  if (repository.addAdBlockDomain(newDomainInput)) {
                    newDomainInput = ""
                    onSettingsChanged()
                    SafeToast.show(context, "تمت إضافة النطاق لقائمة الحظر")
                  } else {
                    SafeToast.show(context, "أدخل نطاقاً صحيحاً غير مكرر")
                  }
                },
                testTag = "btn_add_adblock_domain"
              )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              adBlockDomains.take(25).forEachIndexed { idx, domain ->
                if (idx > 0) HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween
                ) {
                  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                      text = domain,
                      color = AppColors.TextPrimary,
                      fontSize = 13.sp,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                      modifier = Modifier.weight(1f)
                    )
                  }
                  AppIconButton(
                    icon = AppIcons.Trash,
                    contentDescription = "إزالة $domain",
                    tint = AppColors.Danger,
                    iconSize = 18.dp,
                    onClick = {
                      repository.removeAdBlockDomain(domain)
                      onSettingsChanged()
                    }
                  )
                }
              }
              if (adBlockDomains.size > 25) {
                Text(
                  text = "+ ${adBlockDomains.size - 25} نطاق إضافي محظور".toWesternDigits(),
                  color = AppColors.TextSecondary,
                  fontSize = 12.sp
                )
              }
            }

            AppOutlineButton(
              text = "استعادة القائمة الافتراضية",
              icon = AppIcons.Refresh,
              onClick = {
                repository.resetAdBlockDomains()
                onSettingsChanged()
                SafeToast.show(context, "تمت استعادة قائمة الحظر الافتراضية")
              },
              modifier = Modifier.fillMaxWidth(),
              testTag = "btn_reset_adblock_domains"
            )
          }
        }
      }

      // AdGuard Private DNS Guidance
      AppCardContainer(backgroundColor = AppColors.SurfaceAlt) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Text(
            text = "AdGuard Private DNS",
            color = AppColors.TextPrimary,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold
          )
          Text(
            text = "يمكنك إضافته في إعدادات الشبكة بالنظام لحماية إضافية:",
            color = AppColors.TextSecondary,
            fontSize = 12.5.sp
          )

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(AppRadius.ButtonShape)
              .background(AppColors.Background)
              .border(1.dp, AppColors.Border, AppRadius.ButtonShape)
              .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              text = adguardDnsHost,
              color = AppColors.Accent,
              fontSize = 13.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f)
            )
            AppIconButton(
              icon = AppIcons.Copy,
              contentDescription = "نسخ عنوان DNS",
              tint = AppColors.Accent,
              onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("AdGuard DNS", adguardDnsHost))
                SafeToast.show(context, "تم نسخ: $adguardDnsHost")
              }
            )
          }

          AppOutlineButton(
            text = "فتح إعدادات DNS في النظام",
            icon = AppIcons.Settings,
            onClick = {
              try {
                context.startActivity(
                  Intent(Settings.ACTION_WIRELESS_SETTINGS).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
                )
              } catch (_: Exception) {
                try {
                  context.startActivity(
                    Intent(Settings.ACTION_SETTINGS).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
                  )
                } catch (_: Exception) {
                  SafeToast.show(context, "افتح الإعدادات > الشبكة > DNS الخاص", isLong = true)
                }
              }
            },
            modifier = Modifier.fillMaxWidth()
          )
        }
      }

      Spacer(modifier = Modifier.height(2.dp))

      AppPrimaryButton(
        text = "حفظ وإغلاق",
        icon = AppIcons.Check,
        onClick = {
          SafeToast.show(context, "تم حفظ إعدادات الحماية")
          onDismiss()
        },
        modifier = Modifier.fillMaxWidth(),
        testTag = "btn_save_adblock_settings"
      )
    }
  }
}
