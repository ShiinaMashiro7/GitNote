package com.gitnote.app.core.common

import java.io.Serializable
import java.util.Locale

@ConsistentCopyVisibility
data class DiscoverCategory private constructor(
  val key: String,
  val topic: String?,
  val minStars: Int? = null,
  val customLabel: String? = null,
) : Serializable {
  companion object {
    val FOR_YOU = DiscoverCategory("for_you", null)
    val AI_TOOLS = DiscoverCategory("ai_tools", "ai", 200)
    val PRODUCTIVITY = DiscoverCategory("productivity", "productivity", 100)
    val LIFESTYLE = DiscoverCategory("lifestyle", "lifestyle")
    val DESIGN = DiscoverCategory("design", "design", 100)
    val DEVELOPMENT = DiscoverCategory("development", "developer-tools", 200)
    val FUN = DiscoverCategory("fun", "fun", 50)
    val ANDROID = DiscoverCategory("android", "android")
    val IOS = DiscoverCategory("ios", "ios")
    val WEB = DiscoverCategory("web", "web")
    val BACKEND = DiscoverCategory("backend", "backend")
    val DESKTOP = DiscoverCategory("desktop", "desktop")
    val AUTOMATION = DiscoverCategory("automation", "automation")
    val LLM = DiscoverCategory("llm", "llm")
    val MACHINE_LEARNING = DiscoverCategory("machine_learning", "machine-learning")
    val DATA_ANALYSIS = DiscoverCategory("data_analysis", "data-analysis")
    val VISUALIZATION = DiscoverCategory("visualization", "data-visualization")
    val SELF_HOSTED = DiscoverCategory("self_hosted", "self-hosted")
    val OPEN_DATA = DiscoverCategory("open_data", "open-data")
    val EDUCATION = DiscoverCategory("education", "education")
    val GAME = DiscoverCategory("game", "game-development")
    val MUSIC = DiscoverCategory("music", "music")
    val PHOTOGRAPHY = DiscoverCategory("photography", "photography")
    val MAPS = DiscoverCategory("maps", "maps")
    val ACCESSIBILITY = DiscoverCategory("accessibility", "accessibility")
    val NOTE_TAKING = DiscoverCategory("note_taking", "note-taking")
    val NETWORKING = DiscoverCategory("networking", "networking")
    val SMART_HOME = DiscoverCategory("smart_home", "smart-home")
    val entries = listOf(
      FOR_YOU, AI_TOOLS, PRODUCTIVITY, LIFESTYLE, DESIGN, DEVELOPMENT, FUN, ANDROID, IOS, WEB,
      BACKEND, DESKTOP, AUTOMATION, LLM, MACHINE_LEARNING, DATA_ANALYSIS, VISUALIZATION,
      SELF_HOSTED, OPEN_DATA, EDUCATION, GAME, MUSIC, PHOTOGRAPHY, MAPS, ACCESSIBILITY,
      NOTE_TAKING, NETWORKING, SMART_HOME,
    )
    const val MAX_LABEL_LENGTH = 16
    const val MAX_TOPIC_LENGTH = 50
    private val topicPattern = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
    private val topicSeparators = Regex("[^a-z0-9]+")

    fun topicFromEnglish(text: String): String? {
      if (text.any { it.isLetter() && it.code > 127 }) return null
      return text.lowercase(Locale.ROOT)
        .replace(topicSeparators, "-")
        .trim('-')
        .take(MAX_TOPIC_LENGTH)
        .trimEnd('-')
        .takeIf { it.isNotEmpty() }
    }

    fun custom(label: String, topic: String): DiscoverCategory? {
      val name = label.trim()
      val slug = topic.trim().lowercase(Locale.ROOT)
      if (name.isEmpty() || name.length > MAX_LABEL_LENGTH || name.any { it.isISOControl() }) return null
      if (slug.length > MAX_TOPIC_LENGTH || !topicPattern.matches(slug)) return null
      return DiscoverCategory("custom:$slug", slug, customLabel = name)
    }
  }
}
