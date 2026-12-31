package com.example

import com.example.data.TvPreferencesRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryTitleSanitizationTest {

  @Test
  fun stripPortalMediaLabels_cleansArabicPrefixesAndSuffixes() {
    assertEquals("FROM", TvPreferencesRepository.stripPortalMediaLabels("مسلسل FROM"))
    assertEquals("FROM", TvPreferencesRepository.stripPortalMediaLabels("مشاهدة مسلسل FROM الموسم الثاني الحلقة 3 مترجم"))
    assertEquals("The Simpsons", TvPreferencesRepository.stripPortalMediaLabels("انمي The Simpsons الموسم 31 الحلقة 22"))
    assertEquals("Inception", TvPreferencesRepository.stripPortalMediaLabels("فيلم Inception مترجم اون لاين"))
  }

  @Test
  fun sanitizeRealMediaTitle_neverRetainsPortalWords() {
    assertEquals(
      "FROM",
      TvPreferencesRepository.sanitizeRealMediaTitle(rawTitle = "مسلسل FROM")
    )
    assertEquals(
      "FROM",
      TvPreferencesRepository.sanitizeRealMediaTitle(rawTitle = "مسلسل FROM الموسم الثالث الحلقة 5 مترجم")
    )
  }
}
