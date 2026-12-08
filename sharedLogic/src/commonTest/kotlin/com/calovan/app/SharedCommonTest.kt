package com.calovan.app

import com.calovan.app.core.CalovanRuntimeConfig
import com.calovan.app.core.runSuspendCatching
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class SharedCommonTest {

  @Test
  fun suspendResultPreservesCoroutineCancellation() = runTest {
    assertFailsWith<CancellationException> {
      runSuspendCatching<Unit> { throw CancellationException("test cancellation") }
    }
  }

  @Test
  fun runtimeConfigKeepsTheWorkerAuthenticationOrigin() {
    assertEquals("flare://mobile", CalovanRuntimeConfig().appOrigin)
    assertFailsWith<IllegalArgumentException> { CalovanRuntimeConfig(appOrigin = "https://app") }
  }
}
