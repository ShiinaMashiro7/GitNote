package com.gitnote.app.feature.ai

import com.gitnote.app.core.model.Repository

internal const val AI_TEST_REPO_ID: Long = 42L

internal fun aiTestRepo(
  name: String = "alpine",
  id: Long = AI_TEST_REPO_ID,
): Repository =
  Repository(
    id = id,
    fullName = "north/$name",
    ownerLogin = "north",
    name = name,
    description = "把海拔数据画成雪山插画",
    language = "Rust",
    stars = 968,
    forks = 7,
    topics = listOf("design"),
    defaultBranch = "main",
    htmlUrl = "https://github.com/north/$name",
    licenseSpdx = "MIT",
    isArchived = false,
    coverUrl = null,
    pushedAt = null,
    createdAt = null,
    updatedAt = null,
    fetchedAt = 0L,
  )
