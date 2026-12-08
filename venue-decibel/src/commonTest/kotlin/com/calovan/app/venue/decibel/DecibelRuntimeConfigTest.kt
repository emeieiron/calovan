package com.calovan.app.venue.decibel

import kotlin.test.Test
import kotlin.test.assertEquals

class DecibelRuntimeConfigTest {
  @Test
  fun anUnconfiguredBuildReachesTheMainnetWorker() {
    val runtime = DecibelRuntimeConfig()

    assertEquals("https://api.calovan.xyz/aptos/v1", runtime.aptosFullnodeUrl)
  }

  @Test
  fun localWorkerConfigurationRemainsAvailableForAndroidDevelopment() {
    // The Android Emulator routes 10.0.2.2 to the development host.
    val runtime = DecibelRuntimeConfig(workerBaseUrl = "http://10.0.2.2:8787")

    assertEquals("http://10.0.2.2:8787/aptos/v1", runtime.aptosFullnodeUrl)
    assertEquals("ws://10.0.2.2:8787/decibel/ws", runtime.decibelWebSocketUrl)
  }

  @Test
  fun secureWorkerUrlMapsToSecureWebSocketUrl() {
    val runtime = DecibelRuntimeConfig(workerBaseUrl = "https://worker.example")

    assertEquals("wss://worker.example/decibel/ws", runtime.decibelWebSocketUrl)
  }
}
