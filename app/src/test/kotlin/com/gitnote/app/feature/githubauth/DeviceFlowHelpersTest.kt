package com.gitnote.app.feature.githubauth

import com.gitnote.app.core.model.DeviceCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Device Flow 纯工具测试：https 校验与倒计时格式。 */
class DeviceFlowHelpersTest {

  private fun device(
    verificationUri: String = "https://github.com/login/device",
    verificationUriComplete: String? = null,
  ) = DeviceCode(
    deviceCode = "device",
    userCode = "ABCD-1234",
    verificationUri = verificationUri,
    verificationUriComplete = verificationUriComplete,
    expiresInSeconds = 900,
    intervalSeconds = 5,
  )

  @Test
  fun `prefers verificationUriComplete when it is https`() {
    val url = secureVerificationUrl(
      device(verificationUriComplete = "https://github.com/login/device?user_code=ABCD-1234"),
    )
    assertEquals("https://github.com/login/device?user_code=ABCD-1234", url)
  }

  @Test
  fun `falls back to verificationUri when complete is absent`() {
    assertEquals("https://github.com/login/device", secureVerificationUrl(device()))
  }

  @Test
  fun `falls back to https verificationUri when complete is not https`() {
    val httpComplete = secureVerificationUrl(
      device(verificationUriComplete = "http://github.com/login/device?user_code=ABCD-1234"),
    )
    assertEquals("https://github.com/login/device", httpComplete)

    val scriptComplete = secureVerificationUrl(
      device(verificationUriComplete = "javascript:alert(1)"),
    )
    assertEquals("https://github.com/login/device", scriptComplete)
  }

  @Test
  fun `trims surrounding whitespace from https url`() {
    assertEquals(
      "https://github.com/login/device",
      secureVerificationUrl(device(verificationUri = "  https://github.com/login/device  ")),
    )
  }

  @Test
  fun `rejects non https schemes`() {
    assertNull(secureVerificationUrl(device(verificationUri = "http://github.com/login/device")))
    assertNull(secureVerificationUrl(device(verificationUri = "javascript:alert(1)")))
    assertNull(secureVerificationUrl(device(verificationUri = "github.com/login/device")))
    assertNull(secureVerificationUrl(device(verificationUri = "//github.com/login/device")))
    assertNull(secureVerificationUrl(device(verificationUri = "https://")))
    assertNull(
      secureVerificationUrl(
        device(
          verificationUri = "http://github.com/login/device",
          verificationUriComplete = "http://evil.example",
        ),
      ),
    )
  }

  @Test
  fun `rejects url with inner whitespace or control characters`() {
    assertNull(secureVerificationUrl(device(verificationUri = "https://github.com/login device")))
    assertNull(secureVerificationUrl(device(verificationUri = "https://github.com/login\n/device")))
    assertNull(secureVerificationUrl(device(verificationUri = "https://github.com/login\u0000/device")))
  }

  @Test
  fun `formats countdown as minutes and seconds`() {
    assertEquals("00:00", formatCountdown(0))
    assertEquals("00:00", formatCountdown(-5))
    assertEquals("00:05", formatCountdown(5))
    assertEquals("00:59", formatCountdown(59))
    assertEquals("01:00", formatCountdown(60))
    assertEquals("15:00", formatCountdown(900))
    assertEquals("59:59", formatCountdown(3599))
  }

  @Test
  fun `formats countdown over one hour with hours`() {
    assertEquals("1:00:00", formatCountdown(3600))
    assertEquals("1:01:01", formatCountdown(3661))
    assertEquals("25:00:00", formatCountdown(90_000))
  }
}
