package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
  val isAdBlockEnabled by remember { mutableStateOf(repository.isAdBlockEnabled()) }
  var isStrictPopupBlocker by remember { mutableStateOf(repository.isStrictPopupBlockerEnabled()) }
  var isStrictIframeSandbox by remember { mutableStateOf(repository.isStrictIframeSandboxEnabled()) }
  var isAdGuardDnsEnabled by remember { mutableStateOf(repository.isAdGuardDnsEnabled()) }
  val blockedAdsCount by repository.blockedAdsCountFlow.collectAsState()

  val adguardDnsHost = "dns.adguard-dns.com"

  AppBottomSheetContainer(
    title = "مانع الإعلانات والحماية",
    subtitle = "حظر الإعلانات والنوافذ المنبثقة",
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
              text = if (isAdBlockEnabled && isStrictPopupBlocker) "الحماية مفعّلة" else "الحماية جزئية",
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
          title = "حظر النوافذ المنبثقة",
          subtitle = "منع الإعلانات والتحويلات التلقائية",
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
                Toast.makeText(context, "تم نسخ: $adguardDnsHost", Toast.LENGTH_SHORT).show()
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
                  Toast.makeText(context, "افتح الإعدادات > الشبكة > DNS الخاص", Toast.LENGTH_LONG).show()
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
          Toast.makeText(context, "تم حفظ إعدادات الحماية", Toast.LENGTH_SHORT).show()
          onDismiss()
        },
        modifier = Modifier.fillMaxWidth(),
        testTag = "btn_save_adblock_settings"
      )
    }
  }
}
