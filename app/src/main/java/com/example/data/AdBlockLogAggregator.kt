package com.example.data

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 9.4 Aggregates blocked ad requests per host and logs at most one summary line
 * per host per 30 seconds: `[ADBLOCK] host=x.com count=14`.
 */
object AdBlockLogAggregator {
  const val FLUSH_INTERVAL_MS = 30_000L

  private data class Bucket(
    val count: AtomicInteger = AtomicInteger(0),
    @Volatile var lastFlushMs: Long = 0L
  )

  private val buckets = ConcurrentHashMap<String, Bucket>()

  fun recordBlocked(rawHostOrUrl: String, nowMs: Long = System.currentTimeMillis()) {
    val clean = rawHostOrUrl.trim().lowercase(Locale.US)
      .removePrefix("hijack:")
      .let { if (it.contains("://")) ServerRanker.extractHost(it) else it.substringBefore('/').substringBefore(':') }
      .removePrefix("www.")
      .ifBlank { return }

    val bucket = buckets.getOrPut(clean) { Bucket(lastFlushMs = nowMs) }
    val total = bucket.count.incrementAndGet()
    if ((nowMs - bucket.lastFlushMs) >= FLUSH_INTERVAL_MS) {
      val flushed = bucket.count.getAndSet(0)
      bucket.lastFlushMs = nowMs
      if (flushed > 0) {
        AppDiagnosticsLogger.log("ADBLOCK", "[ADBLOCK] host=$clean count=$flushed")
      }
    } else if (total == 1 && bucket.lastFlushMs == 0L) {
      bucket.lastFlushMs = nowMs
    }
  }

  fun flushAll(nowMs: Long = System.currentTimeMillis()) {
    for ((host, bucket) in buckets) {
      val flushed = bucket.count.getAndSet(0)
      bucket.lastFlushMs = nowMs
      if (flushed > 0) {
        AppDiagnosticsLogger.log("ADBLOCK", "[ADBLOCK] host=$host count=$flushed")
      }
    }
  }
}
