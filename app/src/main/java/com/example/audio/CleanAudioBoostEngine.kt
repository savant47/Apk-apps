package com.example.audio

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import com.example.data.AppDiagnosticsLogger
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Clean, Distortion-Free Audio Boost DSP Engine (0% - 400%).
 *
 * Dual-tier architecture designed for both modern Android devices and low-RAM Android 7.1.2 (SDK 25) TV boxes:
 * - Tier 1 (Android 9+ / API 28+): Uses Android's DynamicsProcessing with a calibrated pre-gain,
 *   dialogue-friendly 3-band EQ, gentle multiband compression (MBC), and a -1.0 dB brickwall Limiter
 *   so 400% boost maximizes perceived loudness with ZERO harsh digital clipping.
 * - Tier 2 (Android 7.1.2 / API 25-27): Uses lightweight LoudnessEnhancer (with Android's built-in
 *   DRC soft-limiter) on a smooth psychoacoustic curve up to +1800 mB, paired with an optional
 *   lightweight Equalizer above 180% that trims mud/sub-bass overload (<= 100 Hz) and lifts
 *   vocal clarity (1-4 kHz) so dialogue stays clear even on small TV speakers.
 */
object CleanAudioBoostMath {
  const val MIN_BOOST_PERCENT = 0
  const val MAX_BOOST_PERCENT = 400
  const val MAX_LOUDNESS_GAIN_MB = 1800 // +18.0 dB ceiling for 400% perceived loudness
  const val MAX_DYNAMICS_PREGAIN_DB = 18.0f

  fun clampBoostPercent(percent: Int): Int =
    percent.coerceIn(MIN_BOOST_PERCENT, MAX_BOOST_PERCENT)

  /**
   * Computes ExoPlayer's linear volume scalar (`0.0f..1.0f`).
   * Below 100% attenuates directly; at or above 100% locks player volume at 1.0f and engages DSP boost.
   */
  fun computePlayerLinearVolume(boostPercent: Int): Float {
    val pct = clampBoostPercent(boostPercent)
    return if (pct <= 100) pct / 100f else 1.0f
  }

  /**
   * Computes smooth psychoacoustic LoudnessEnhancer gain in millibels (`0..1800 mB`) for 101%..400%.
   * Uses a logarithmic compression curve so 150%-250% provides rapid clarity gains while 300%-400%
   * tapers gracefully toward +18 dB to avoid overloading Android 7.1.2 audio HAL mixers.
   */
  fun computeTargetGainMb(boostPercent: Int): Int {
    val pct = clampBoostPercent(boostPercent)
    if (pct <= 100) return 0
    val extraRatio = (pct - 100) / 300.0 // 0.0 .. 1.0
    val normalizedCurve = ln(1.0 + extraRatio * 5.0) / ln(6.0)
    return (normalizedCurve * MAX_LOUDNESS_GAIN_MB).roundToInt().coerceIn(0, MAX_LOUDNESS_GAIN_MB)
  }

  /**
   * Computes DynamicsProcessing pre-gain in dB (`0.0f..18.0f dB`) for API 28+ devices.
   */
  fun computeDynamicsPreGainDb(boostPercent: Int): Float {
    val pct = clampBoostPercent(boostPercent)
    if (pct <= 100) return 0f
    return computeTargetGainMb(pct) / 100f
  }

  /**
   * Computes clean anti-distortion Equalizer band adjustment in millibels for a given center frequency (Hz).
   * Only engages above 180% boost to keep 100%-180% completely flat/transparent.
   * - <= 120 Hz: gentle -150..-250 mB cut prevents sub-bass clipping on small TV/phone speakers.
   * - 1000..4000 Hz: gentle +100..+200 mB lift enhances speech/dialogue intelligibility.
   */
  fun computeVoiceClarityEqMillibels(boostPercent: Int, centerFreqHz: Int): Int {
    val pct = clampBoostPercent(boostPercent)
    if (pct <= 180) return 0
    val intensity = ((pct - 180) / 220f).coerceIn(0f, 1f)
    return when {
      centerFreqHz <= 120 -> (-240f * intensity).roundToInt()
      centerFreqHz in 1000..4200 -> (190f * intensity).roundToInt()
      centerFreqHz >= 9000 -> (-90f * intensity).roundToInt() // tame harsh sibilance at extreme boost
      else -> 0
    }
  }
}

/**
 * Helper for safe Android STREAM_MUSIC device volume control (synced with hardware keys).
 */
object DeviceVolumeHelper {
  data class VolumeSnapshot(
    val currentIndex: Int,
    val maxIndex: Int,
    val percent: Int,
    val isMuted: Boolean
  )

  fun readMusicVolume(context: Context): VolumeSnapshot {
    return try {
      val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
      if (am == null) {
        VolumeSnapshot(currentIndex = 10, maxIndex = 15, percent = 67, isMuted = false)
      } else {
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        val pct = ((cur.toFloat() / max.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        VolumeSnapshot(currentIndex = cur, maxIndex = max, percent = pct, isMuted = cur == 0)
      }
    } catch (_: Throwable) {
      VolumeSnapshot(currentIndex = 10, maxIndex = 15, percent = 67, isMuted = false)
    }
  }

  fun setMusicVolumePercent(context: Context, percent: Int): VolumeSnapshot {
    try {
      val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return readMusicVolume(context)
      val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
      val targetIndex = ((percent.coerceIn(0, 100) / 100f) * max).roundToInt().coerceIn(0, max)
      am.setStreamVolume(AudioManager.STREAM_MUSIC, targetIndex, 0)
    } catch (_: Throwable) {}
    return readMusicVolume(context)
  }

  fun stepMusicVolume(context: Context, deltaSteps: Int): VolumeSnapshot {
    try {
      val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return readMusicVolume(context)
      val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
      val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
      val target = (cur + deltaSteps).coerceIn(0, max)
      am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    } catch (_: Throwable) {}
    return readMusicVolume(context)
  }
}

/**
 * Stateful per-player audio effect controller. Always call [release] when tearing down ExoPlayer
 * or switching audio sessions to prevent native audio effect leaks on 1GB RAM devices.
 */
class CleanAudioBoostController {
  private var boundSessionId: Int = 0
  private var loudnessEnhancer: LoudnessEnhancer? = null
  private var clarityEqualizer: Equalizer? = null
  private var dynamicsProcessing: Any? = null // Typed as Any to avoid class-verification errors on SDK 25

  var activeEngineLabel: String = "قياسي"
    private set

  fun apply(audioSessionId: Int, boostPercent: Int) {
    val pct = CleanAudioBoostMath.clampBoostPercent(boostPercent)
    if (audioSessionId <= 0) return

    if (boundSessionId != audioSessionId) {
      release()
      boundSessionId = audioSessionId
    }

    if (pct <= 100) {
      disableAllEffects()
      activeEngineLabel = "صوت أصلي نقي"
      return
    }

    // Tier 1: Android 9+ (API 28+) DynamicsProcessing with Multiband Limiter (Zero Clipping)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      val appliedDp = applyDynamicsProcessingApi28(audioSessionId, pct)
      if (appliedDp) {
        // Ensure legacy effects stay disabled when DynamicsProcessing handles the full chain
        try {
          loudnessEnhancer?.setTargetGain(0)
          loudnessEnhancer?.enabled = false
        } catch (_: Throwable) {}
        try {
          clarityEqualizer?.enabled = false
        } catch (_: Throwable) {}
        activeEngineLabel = "محدد ذكي منع التشويش (Limiter)"
        return
      }
    }

    // Tier 2: Android 7.1.2 (API 25-27) & fallback — Soft-Limited LoudnessEnhancer + Clarity EQ
    applyLegacyCleanBoost(audioSessionId, pct)
  }

  private fun applyDynamicsProcessingApi28(sessionId: Int, boostPercent: Int): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
    return try {
      val dp = (dynamicsProcessing as? DynamicsProcessing) ?: run {
        val config = DynamicsProcessing.Config.Builder(
          DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
          1,     // channelCount (applied uniformly across output)
          true,  // preEqInUse
          3,     // preEqBandCount (Low / Vocal Mid / High)
          true,  // mbcInUse (Multiband compressor keeps dialogue level steady)
          3,     // mbcBandCount
          false, // postEqInUse
          0,     // postEqBandCount
          true   // limiterInUse (Brickwall anti-clipping limiter!)
        ).build()
        DynamicsProcessing(0, sessionId, config).also { dynamicsProcessing = it }
      }

      val preGainDb = CleanAudioBoostMath.computeDynamicsPreGainDb(boostPercent)
      val intensity = ((boostPercent - 100) / 300f).coerceIn(0f, 1f)

      // 3-band Pre-EQ: trim sub-bass rumble, lift vocal clarity, gently tame harsh highs
      val preEq = DynamicsProcessing.Eq(true, true, 3).apply {
        getBand(0).apply {
          isEnabled = true
          cutoffFrequency = 140f
          gain = -2.2f * intensity
        }
        getBand(1).apply {
          isEnabled = true
          cutoffFrequency = 3600f
          gain = 2.0f * intensity
        }
        getBand(2).apply {
          isEnabled = true
          cutoffFrequency = 14000f
          gain = -0.8f * intensity
        }
      }
      dp.setPreEqAllChannelsTo(preEq)

      // Gentle 3-band Compressor raises quiet dialogue without pumping loud explosions
      val mbc = DynamicsProcessing.Mbc(true, true, 3).apply {
        val cutoffs = floatArrayOf(180f, 3800f, 16000f)
        for (b in 0 until 3) {
          getBand(b).apply {
            isEnabled = true
            cutoffFrequency = cutoffs[b]
            attackTime = 8f
            releaseTime = 80f
            ratio = 2.2f + (1.3f * intensity)
            threshold = -14f - (6f * intensity)
            kneeWidth = 6f
            noiseGateThreshold = -70f
            expanderRatio = 1.0f
            preGain = if (b == 1) preGainDb * 0.45f else preGainDb * 0.30f
            postGain = 0f
          }
        }
      }
      dp.setMbcAllChannelsTo(mbc)

      // Brickwall Soft Limiter at -1.0 dB prevents any clipping/distortion even at 400%
      val limiter = DynamicsProcessing.Limiter(
        true,
        true,
        0,
        2.0f,       // fast attack (ms)
        60.0f,      // smooth release (ms)
        10.0f,      // high limiting ratio
        -1.0f,      // threshold (dB) — hard ceiling below 0 dBFS
        preGainDb * 0.58f // clean makeup post-gain before ceiling
      )
      dp.setLimiterAllChannelsTo(limiter)
      dp.setInputGainAllChannelsTo(preGainDb * 0.25f)
      dp.enabled = true
      true
    } catch (t: Throwable) {
      AppDiagnosticsLogger.log("AudioDSP", "DynamicsProcessing unavailable (${t.message}), using LoudnessEnhancer", isError = false)
      try {
        (dynamicsProcessing as? DynamicsProcessing)?.release()
      } catch (_: Throwable) {}
      dynamicsProcessing = null
      false
    }
  }

  private fun applyLegacyCleanBoost(sessionId: Int, boostPercent: Int) {
    try {
      val enhancer = loudnessEnhancer ?: LoudnessEnhancer(sessionId).also { loudnessEnhancer = it }
      val targetGainMb = CleanAudioBoostMath.computeTargetGainMb(boostPercent)
      enhancer.setTargetGain(targetGainMb)
      enhancer.enabled = targetGainMb > 0
      activeEngineLabel = if (boostPercent > 180) {
        "تضخيم نقي + تنقية الحوار"
      } else {
        "تضخيم ناعم بدون تشويش"
      }
    } catch (t: Throwable) {
      AppDiagnosticsLogger.log("AudioDSP", "LoudnessEnhancer error: ${t.message}", isError = false)
    }

    // Lightweight Equalizer shaping only when boost > 180% to preserve speaker clarity on Android 7.1.2
    if (boostPercent > 180) {
      try {
        val eq = clarityEqualizer ?: Equalizer(0, sessionId).also { clarityEqualizer = it }
        val bands = eq.numberOfBands.toInt()
        val levelRange = eq.bandLevelRange
        val minLevel = levelRange.getOrNull(0)?.toInt() ?: -1500
        val maxLevel = levelRange.getOrNull(1)?.toInt() ?: 1500
        for (i in 0 until bands) {
          val bandIdx = i.toShort()
          val centerHz = eq.getCenterFreq(bandIdx) / 1000 // API returns milliHertz
          val targetMb = CleanAudioBoostMath.computeVoiceClarityEqMillibels(boostPercent, centerHz)
            .coerceIn(minLevel, maxLevel)
          eq.setBandLevel(bandIdx, targetMb.toShort())
        }
        eq.enabled = true
      } catch (_: Throwable) {
        // Equalizer is optional; LoudnessEnhancer alone remains active
      }
    } else {
      try {
        clarityEqualizer?.enabled = false
      } catch (_: Throwable) {}
    }
  }

  private fun disableAllEffects() {
    try {
      loudnessEnhancer?.setTargetGain(0)
      loudnessEnhancer?.enabled = false
    } catch (_: Throwable) {}
    try {
      clarityEqualizer?.enabled = false
    } catch (_: Throwable) {}
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      try {
        (dynamicsProcessing as? DynamicsProcessing)?.enabled = false
      } catch (_: Throwable) {}
    }
  }

  fun release() {
    boundSessionId = 0
    try {
      loudnessEnhancer?.enabled = false
      loudnessEnhancer?.release()
    } catch (_: Throwable) {}
    loudnessEnhancer = null

    try {
      clarityEqualizer?.enabled = false
      clarityEqualizer?.release()
    } catch (_: Throwable) {}
    clarityEqualizer = null

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      try {
        (dynamicsProcessing as? DynamicsProcessing)?.enabled = false
        (dynamicsProcessing as? DynamicsProcessing)?.release()
      } catch (_: Throwable) {}
    }
    dynamicsProcessing = null
  }
}
