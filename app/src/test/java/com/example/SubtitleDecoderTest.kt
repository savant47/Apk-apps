package com.example

import com.example.data.SubtitleDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SubtitleDecoderTest {

  @Test
  fun decodeWindows1256ArabicSrt_parsesCuesAndSingleDigitHours() {
    val arabicLine = "مرحباً بك في مسلسل إشارة"
    val srtText = """
      1
      0:00:01,500 --> 0:00:04,250
      $arabicLine

      2
      00:00:05.000 --> 00:00:08.100
      <i>هل تسمعني؟</i>
    """.trimIndent()

    val cp1256Bytes = srtText.toByteArray(Charset.forName("windows-1256"))
    val decoded = SubtitleDecoder.decodeBytesWithArabicSupport(cp1256Bytes)
    val cues = SubtitleDecoder.parseSubtitleCues(decoded)

    assertEquals(2, cues.size)
    assertEquals(1500L, cues[0].startMs)
    assertEquals(4250L, cues[0].endMs)
    assertEquals(arabicLine, cues[0].text)
    assertEquals("هل تسمعني؟", cues[1].text)
  }

  @Test
  fun convertAssToWebVtt_parsesDialogueAndPreservesCommas() {
    val ass = """
      [Script Info]
      Title: Signal S01E13

      [Events]
      Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
      Dialogue: 0,0:00:02.15,0:00:05.60,Default,,0,0,0,,{\an8}مرحباً، هل أنت هناك؟\Nنعم، أنا أسمعك.
      Dialogue: 0,0:01:10.00,0:01:12.50,Default,,0,0,0,,انتهى الوقت
    """.trimIndent()

    val vtt = SubtitleDecoder.convertRawToCleanWebVtt(ass)
    assertTrue(vtt.startsWith("WEBVTT"))
    assertTrue(vtt.contains("00:00:02.150 --> 00:00:05.600"))

    val cues = SubtitleDecoder.parseSubtitleCues(ass)
    assertEquals(2, cues.size)
    assertEquals("مرحباً، هل أنت هناك؟\nنعم، أنا أسمعك.", cues[0].text)
    assertEquals(70_000L, cues[1].startMs)
    assertEquals(72_500L, cues[1].endMs)
  }

  @Test
  fun zipWrappedSrt_extractsLargestValidEntry() {
    val smallSrt = """
      1
      00:00:01,000 --> 00:00:02,000
      short
    """.trimIndent()
    val fullSrt = """
      1
      00:00:01,000 --> 00:00:03,000
      Signal Episode 13 line one

      2
      00:00:04,000 --> 00:00:06,000
      Signal Episode 13 line two with more text
    """.trimIndent()

    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zos ->
      zos.putNextEntry(ZipEntry("readme.txt"))
      zos.write("not a subtitle".toByteArray(Charsets.UTF_8))
      zos.closeEntry()

      zos.putNextEntry(ZipEntry("small.srt"))
      zos.write(smallSrt.toByteArray(Charsets.UTF_8))
      zos.closeEntry()

      zos.putNextEntry(ZipEntry("Signal.S01E13.ar.srt"))
      zos.write(fullSrt.toByteArray(Charsets.UTF_8))
      zos.closeEntry()
    }

    val decoded = SubtitleDecoder.decodeRawSubtitleBytes(
      rawBytes = baos.toByteArray(),
      downloadUrl = "https://example.com/sub/download?id=123",
      releaseHint = "Signal S1 E13",
      languageCode = "ar"
    )
    val cues = SubtitleDecoder.parseSubtitleCues(decoded)
    assertEquals(2, cues.size)
    assertTrue(cues[0].text.contains("line one"))
  }

  @Test
  fun htmlChallengePage_isRejectedWithZeroCues() {
    val cloudflareHtml = """
      <!DOCTYPE html>
      <html><head><title>Just a moment...</title></head>
      <body>Checking your browser before accessing the site.</body></html>
    """.trimIndent()

    assertTrue(SubtitleDecoder.isHtmlOrChallengePage(cloudflareHtml))
    assertEquals("", SubtitleDecoder.convertRawToCleanWebVtt(cloudflareHtml))
    assertTrue(SubtitleDecoder.parseSubtitleCues(cloudflareHtml).isEmpty())

    val normalSrtWithTags = """
      1
      00:00:01,000 --> 00:00:02,000
      <i>Hello</i>
    """.trimIndent()
    assertFalse(SubtitleDecoder.isHtmlOrChallengePage(normalSrtWithTags))
    assertEquals(1, SubtitleDecoder.parseSubtitleCues(normalSrtWithTags).size)

    val diag = SubtitleDecoder.buildRejectionDiagnostic(cloudflareHtml.length, "text/html", cloudflareHtml)
    assertTrue(diag.contains("[Subtitles] Rejected empty subtitle:"))
    assertTrue(diag.contains("contentType=text/html"))
  }

  @Test
  fun utf16LeBom_decodesArabicSrtCleanly() {
    val srt = "1\n00:00:01,000 --> 00:00:03,000\nترجمة اختبار\n"
    val bom = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    val bytes = bom + srt.toByteArray(Charsets.UTF_16LE)
    val decoded = SubtitleDecoder.decodeBytesWithArabicSupport(bytes)
    val cues = SubtitleDecoder.parseSubtitleCues(decoded)
    assertEquals(1, cues.size)
    assertEquals("ترجمة اختبار", cues[0].text)
  }
}
