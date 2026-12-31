package com.gitnote.app.core.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
  @Test
  fun `compares semantic app versions`() {
    assertTrue(UpdateChecker.isNewer("0.0.3", "0.0.2"))
    assertTrue(UpdateChecker.isNewer("1.0.0", "0.9.9"))
    assertFalse(UpdateChecker.isNewer("0.0.2", "0.0.2"))
    assertFalse(UpdateChecker.isNewer("0.0.1", "0.0.2"))
  }

  @Test
  fun `accepts optional v prefix and prerelease suffix`() {
    assertTrue(UpdateChecker.isNewer("v0.0.3-beta", "0.0.2"))
    assertFalse(UpdateChecker.isNewer("latest", "0.0.2"))
  }
}
