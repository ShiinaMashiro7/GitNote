package com.gitnote.app.app

import kotlinx.serialization.Serializable

/**
 * Navigation Compose 的类型安全路由。后续功能路由继续在此声明。
 */
@Serializable
data object Onboarding

@Serializable
data object Discover

@Serializable
data object Hot

@Serializable
data object Library

@Serializable
data object Profile

@Serializable
data class Search(val origin: String = "discover")

@Serializable
data class Author(val login: String)

@Serializable
data class Detail(val repoId: Long)

/** AI 速览独立页；所有列表/详情入口都导航到这里，不再使用底部抽屉。 */
@Serializable
data class AiOverview(val repoId: Long)

@Serializable
data object History

@Serializable
data object HiddenRepos

@Serializable
data object AiSettings

@Serializable
data object NetworkSettings

@Serializable
data object TranslationSettings

@Serializable
data object GitHubAuth

@Serializable
data object AppUpdate
