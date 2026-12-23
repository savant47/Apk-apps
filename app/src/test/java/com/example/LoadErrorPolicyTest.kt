package com.example

import com.example.data.ServerFailoverSelector
import org.junit.Assert.assertEquals
import org.junit.Test

class LoadErrorPolicyTest {

  @Test
  fun transientHttpCodes_retryFourTimesWithExpectedBackoff() {
    val transientCodes = listOf(502, 503, 504, 429)
    for (code in transientCodes) {
      assertEquals("HTTP $code attempt 1", 800L, ServerFailoverSelector.getRetryDelayMsForHttpStatus(code, 1))
      assertEquals("HTTP $code attempt 2", 1500L, ServerFailoverSelector.getRetryDelayMsForHttpStatus(code, 2))
      assertEquals("HTTP $code attempt 3", 2500L, ServerFailoverSelector.getRetryDelayMsForHttpStatus(code, 3))
      assertEquals("HTTP $code attempt 4", 3500L, ServerFailoverSelector.getRetryDelayMsForHttpStatus(code, 4))
      assertEquals("HTTP $code attempt 5 should abort", -1L, ServerFailoverSelector.getRetryDelayMsForHttpStatus(code, 5))
    }
  }

  @Test
  fun permanentHttpCodes_fastFailImmediately() {
    val permanentCodes = listOf(403, 404, 410)
    for (code in permanentCodes) {
      assertEquals("HTTP $code must abort with 0 retries", -1L, ServerFailoverSelector.getRetryDelayMsForHttpStatus(code, 1))
    }
  }
}
