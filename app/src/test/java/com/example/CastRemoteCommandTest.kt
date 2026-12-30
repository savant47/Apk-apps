package com.example

import com.example.cast.CastDpadKey
import com.example.cast.CastRemoteCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastRemoteCommandTest {

  @Test
  fun keyCommandRoundTripsJson() {
    val cmd = CastRemoteCommand.Key(CastDpadKey.CENTER)
    val json = cmd.toJsonString()
    val parsed = CastRemoteCommand.fromJsonString(json)
    assertTrue(parsed is CastRemoteCommand.Key)
    assertEquals(CastDpadKey.CENTER, (parsed as CastRemoteCommand.Key).key)

    // Wire aliases (DPAD_UP, BACK, OK)
    assertEquals(
      CastRemoteCommand.Key(CastDpadKey.UP),
      CastRemoteCommand.fromJsonString("""{"type":"key","key":"DPAD_UP"}""")
    )
    assertEquals(
      CastRemoteCommand.Key(CastDpadKey.BACK),
      CastRemoteCommand.fromJsonString("""{"type":"key","key":"BACK"}""")
    )
    assertEquals(
      CastRemoteCommand.Key(CastDpadKey.CENTER),
      CastRemoteCommand.fromJsonString("""{"type":"key","key":"OK"}""")
    )
  }

  @Test
  fun volumeCommandRoundTripsJson() {
    for (vol in CastRemoteCommand.Volume.VolumeAction.values()) {
      val cmd = CastRemoteCommand.Volume(vol)
      val parsed = CastRemoteCommand.fromJsonString(cmd.toJsonString())
      assertNotNull(parsed)
      assertEquals(cmd, parsed)
    }
    assertEquals(
      CastRemoteCommand.Volume(CastRemoteCommand.Volume.VolumeAction.MUTE_TOGGLE),
      CastRemoteCommand.fromJsonString("""{"type":"volume","action":"mute"}""")
    )
  }

  @Test
  fun actionCommandsSupportArabicAndEnglishQueries() {
    val goHome = CastRemoteCommand.Action(CastRemoteCommand.Action.RemoteAction.GO_HOME)
    assertEquals(goHome, CastRemoteCommand.fromJsonString(goHome.toJsonString()))

    val arSearch = CastRemoteCommand.Action(
      CastRemoteCommand.Action.RemoteAction.OPEN_SEARCH,
      "مسلسل الاختيار"
    )
    val parsedAr = CastRemoteCommand.fromJsonString(arSearch.toJsonString()) as CastRemoteCommand.Action
    assertEquals(CastRemoteCommand.Action.RemoteAction.OPEN_SEARCH, parsedAr.action)
    assertEquals("مسلسل الاختيار", parsedAr.query)

    val enSearch = CastRemoteCommand.Action(
      CastRemoteCommand.Action.RemoteAction.OPEN_SEARCH,
      "Breaking Bad"
    )
    val parsedEn = CastRemoteCommand.fromJsonString(enSearch.toJsonString()) as CastRemoteCommand.Action
    assertEquals("Breaking Bad", parsedEn.query)
  }

  @Test
  fun invalidCommandsReturnNull() {
    assertNull(CastRemoteCommand.fromJsonString("not-json"))
    assertNull(CastRemoteCommand.fromJsonString("""{"type":"unknown","key":"up"}"""))
    assertNull(CastRemoteCommand.fromJsonString("""{"type":"key","key":"invalid_key"}"""))
    assertNull(CastRemoteCommand.fromJsonString("""{"type":"volume","action":"explode"}"""))
    assertNull(CastRemoteCommand.fromJsonString("""{"type":"action","action":"hack_tv"}"""))
  }
}
