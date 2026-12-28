package com.gitnote.app.core.common

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DebugLogTest {

  @Test
  fun `event writes a toast event and redacts credentials`() = runTest {
    val lines = mutableListOf<String>()
    val events = mutableListOf<DebugLogEvent>()
    DebugLog.setSink(lines::add)
    try {
      DebugLog.setEnabled(true)
      assertTrue(DebugLog.isEnabled())
      lines.clear()
      val collector =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
          DebugLog.events.collect { events += it }
        }
      runCurrent()

      DebugLog.info("翻译", "块 12345678 命中缓存")
      DebugLog.event("翻译失败", "块 12345678：HTTP 401，Bearer secret-token-123；api_key=sk-live-secret")
      runCurrent()

      assertTrue(lines.any { it.contains("命中缓存") })
      val warning = lines.last()
      assertTrue(warning.contains("翻译失败"))
      assertTrue(warning.contains("HTTP 401"))
      assertFalse(warning.contains("secret-token-123"))
      assertFalse(warning.contains("sk-live-secret"))
      assertTrue(warning.contains("[redacted]"))

      assertEquals(1, events.size)
      assertEquals("翻译失败", events.single().category)
      assertEquals("翻译失败：块 12345678：HTTP 401，Bearer [redacted]；api_key=[redacted]", events.single().text)
      collector.cancel()
    } finally {
      DebugLog.setEnabled(false)
      DebugLog.setSink(null)
    }
  }

  @Test
  fun `disabled debug log writes nothing`() {
    val lines = mutableListOf<String>()
    DebugLog.setSink(lines::add)
    try {
      DebugLog.setEnabled(false)
      DebugLog.info("翻译", "忽略")
      DebugLog.event("翻译失败", "忽略")
      assertTrue(lines.isEmpty())
    } finally {
      DebugLog.setSink(null)
    }
  }
}
