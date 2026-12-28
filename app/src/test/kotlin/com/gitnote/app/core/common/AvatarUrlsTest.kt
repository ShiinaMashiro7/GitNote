package com.gitnote.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AvatarUrlsTest {
  @Test
  fun validLogin_returnsGithubPngUrlWithDefaultSize() {
    assertEquals("https://github.com/octocat.png?size=200", githubAvatarUrl("octocat"))
  }

  @Test
  fun login_isTrimmedBeforeUse() {
    assertEquals("https://github.com/octocat.png?size=200", githubAvatarUrl("  octocat\t"))
  }

  @Test
  fun customSize_isAppendedAsQuery() {
    assertEquals("https://github.com/octocat.png?size=64", githubAvatarUrl("octocat", 64))
  }

  @Test
  fun loginCase_isPreserved() {
    assertEquals("https://github.com/OctoCat.png?size=200", githubAvatarUrl("OctoCat"))
  }

  @Test
  fun singleCharacterAndMaxLengthLogins_areAccepted() {
    assertEquals("https://github.com/a.png?size=200", githubAvatarUrl("a"))
    val maxLogin = "a".repeat(39)
    assertEquals("https://github.com/$maxLogin.png?size=200", githubAvatarUrl(maxLogin))
  }

  @Test
  fun hyphensInsideLogin_areAccepted() {
    assertEquals("https://github.com/my-login.png?size=200", githubAvatarUrl("my-login"))
    assertEquals("https://github.com/a-b-c.png?size=200", githubAvatarUrl("a-b-c"))
  }

  @Test
  fun tooLongLogin_returnsNull() {
    assertNull(githubAvatarUrl("a".repeat(40)))
  }

  @Test
  fun blankOrInvalidCharacters_returnNull() {
    assertNull(githubAvatarUrl(""))
    assertNull(githubAvatarUrl("   "))
    assertNull(githubAvatarUrl("octo cat"))
    assertNull(githubAvatarUrl("octo\ncat"))
    assertNull(githubAvatarUrl("octo_cat"))
    assertNull(githubAvatarUrl("octo.cat"))
    assertNull(githubAvatarUrl("octo/cat"))
    assertNull(githubAvatarUrl("octo?size=1"))
    assertNull(githubAvatarUrl("https://github.com/octocat"))
    assertNull(githubAvatarUrl("@octocat"))
    assertNull(githubAvatarUrl("日本語"))
  }

  @Test
  fun leadingTrailingOrRepeatedHyphens_returnNull() {
    assertNull(githubAvatarUrl("-octocat"))
    assertNull(githubAvatarUrl("octocat-"))
    assertNull(githubAvatarUrl("octo--cat"))
    assertNull(githubAvatarUrl("-"))
  }
}
