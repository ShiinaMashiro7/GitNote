package com.gitnote.app.core.recommendation

import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.model.RecommendationReason
import com.gitnote.app.core.model.Repository
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/** 一条本地行为信号；权重由调用方按“收藏 / Star / 浏览”的强度和衰减算好。 */
data class RecommendationSignal(
  val repo: Repository,
  val weight: Double,
)

/**
 * 本地用户画像。由收藏、Star、浏览历史即时计算，不单独落库：
 * 这些源数据变化后，下次生成推荐会话自然得到新画像，不会出现长期过期的兴趣。
 */
data class RecommendationProfile(
  val topicWeights: Map<String, Double> = emptyMap(),
  val languageWeights: Map<String, Double> = emptyMap(),
  val typeWeights: Map<DiscoverCategory, Double> = emptyMap(),
) {
  /** 只有正向权重代表“用户喜欢什么”；纯负向画像按冷启动处理。 */
  val hasSignals: Boolean
    get() =
      topicWeights.values.any { it > 0.0 } ||
        languageWeights.values.any { it > 0.0 } ||
        typeWeights.values.any { it > 0.0 }
}

/**
 * GitNote 的本地推荐算法（无模型、无后端）。
 *
 * 原则：type 是硬范围。本类不负责发请求，也不负责选择查询范围；它只从信号里提取主题、
 * 语言与 type 权重，并给已属于某个 type 的候选排序。查询组装与稀疏判断见
 * `FeedQueries.discoverBaseQuery` 和 repository 的推荐会话。
 */
object RecommendationEngine {
  /** 浏览历史半衰期；超过约一个月后影响显著变弱。 */
  const val HISTORY_HALF_LIFE_MS: Long = 30L * 24 * 60 * 60 * 1000

  /** 收藏是最明确的主动反馈，Star 次之。 */
  const val SAVED_WEIGHT: Double = 4.0
  const val STARRED_WEIGHT: Double = 3.0

  /** “不感兴趣”的轻微负向权重：多个拒绝会逐步降低同主题/语言/type 的权重，但不直接清空整个类型。 */
  const val DISMISSED_WEIGHT: Double = 0.75

  /** 画像只保留最强的少量主题/语言，避免长尾特征把所有候选都拉成“相似”。 */
  const val MAX_TOPICS: Int = 8
  const val MAX_LANGUAGES: Int = 3

  /** 排序权重。主题相似度优先于语言、热度和新鲜度；所有分量归一化到 0..1。 */
  const val TOPIC_SCORE_WEIGHT: Double = 0.50
  const val LANGUAGE_SCORE_WEIGHT: Double = 0.25
  const val QUALITY_SCORE_WEIGHT_WITH_PROFILE: Double = 0.15
  const val FRESHNESS_SCORE_WEIGHT_WITH_PROFILE: Double = 0.10

  /** 冷启动没有画像时更像“高星 + 近期活跃”的综合榜，而不是只按总星数。 */
  const val QUALITY_SCORE_WEIGHT_COLD: Double = 0.65
  const val FRESHNESS_SCORE_WEIGHT_COLD: Double = 0.35

  /** 上一轮已经展示过、但本次仍被召回时的分数折扣；让刷新/换一批优先出现新仓库。 */
  const val REPEATED_SHOWN_PENALTY: Double = 0.45

  private const val FRESHNESS_HALF_LIFE_DAYS: Double = 180.0
  private const val QUALITY_STAR_CAP: Double = 1_000_000.0
  private const val TOPIC_SATURATION: Double = 3.0

  /**
   * 浏览权重：访问次数提供有限的增益，最近浏览时间按 30 天半衰期衰减。
   * `viewCount` 只作为频率信号，不把一次浏览等同于一次收藏。
   */
  fun historyWeight(viewCount: Int, lastViewedAt: Long, now: Long): Double {
    val age = (now - lastViewedAt).coerceAtLeast(0L)
    val decay = 0.5.pow(age.toDouble() / HISTORY_HALF_LIFE_MS.toDouble())
    val countBoost = 1.0 + ln(1.0 + max(viewCount, 0)).coerceAtMost(1.5)
    return countBoost * decay
  }

  /** 从已经带权重的行为信号聚合画像。主题/语言取最强的前几个，type 权重保留全部。 */
  fun buildProfile(signals: List<RecommendationSignal>): RecommendationProfile {
    val topicWeights = HashMap<String, Double>()
    val languageWeights = HashMap<String, Double>()
    val typeWeights = HashMap<DiscoverCategory, Double>()
    for (signal in signals) {
      val weight = signal.weight
      // 允许负权重：“不感兴趣”通过同一套字段做轻微降权；0 或非有限值忽略。
      if (!weight.isFinite() || weight == 0.0) continue
      val repo = signal.repo
      for (rawTopic in repo.topics) {
        val topic = rawTopic.trim().lowercase()
        if (topic.isNotEmpty()) topicWeights.merge(topic, weight, Double::plus)
      }
      val language = repo.language?.trim()?.lowercase().orEmpty()
      if (language.isNotEmpty()) languageWeights.merge(language, weight, Double::plus)
      val topics = repo.topics.mapTo(HashSet()) { it.trim().lowercase() }
      for (category in typeCategories()) {
        val topic = FeedQueries.discoverTopic(category) ?: continue
        if (topic in topics) typeWeights.merge(category, weight, Double::plus)
      }
    }
    return RecommendationProfile(
      topicWeights = topEntries(topicWeights, MAX_TOPICS),
      languageWeights = topEntries(languageWeights, MAX_LANGUAGES),
      typeWeights = typeWeights.toMap(),
    )
  }

  /**
   * “推荐”作用域关注哪些 type：优先取画像里出现过的 type；没有可识别 type 时返回空，
   * 由调用方回退到全部内置 type（冷启动/信号无法映射到内置类型）。
   */
  fun activeTypes(profile: RecommendationProfile): List<DiscoverCategory> =
    profile.typeWeights.entries
      .filter { it.value > 0.0 }
      .sortedWith(compareByDescending<Map.Entry<DiscoverCategory, Double>> { it.value }.thenBy { DiscoverCategory.entries.indexOf(it.key) })
      .map { it.key }

  /**
   * 对同一批候选排序；返回的仓库仍然全部属于调用方给定的 type 范围。
   * 仅过滤明显无效/归档的条目，收藏、Star、隐藏等业务过滤由调用方完成。
   */
  fun rank(
    candidates: List<Repository>,
    profile: RecommendationProfile,
    now: Long,
    penalizedIds: Set<Long> = emptySet(),
  ): List<Repository> {
    if (candidates.isEmpty()) return emptyList()
    val maxTopicWeight = profile.topicWeights.values.maxOrNull() ?: 0.0
    val maxLanguageWeight = profile.languageWeights.values.maxOrNull() ?: 0.0
    return candidates
      .asSequence()
      .filter { it.id > 0L && !it.isArchived }
      .distinctBy { it.id }
      .map { repo ->
        repo to score(
          repo = repo,
          profile = profile,
          now = now,
          maxTopicWeight = maxTopicWeight,
          maxLanguageWeight = maxLanguageWeight,
          penalized = repo.id in penalizedIds,
        )
      }
      .sortedWith(
        compareByDescending<Pair<Repository, Double>> { it.second }
          .thenByDescending { it.first.stars }
          .thenBy { it.first.id },
      )
      .map { it.first }
      .toList()
  }

  /**
   * 为一张已选中的推荐卡片生成有依据的理由，优先级与排序一致：主题匹配 > 语言匹配 > type 回退。
   * 只使用正权重；负反馈不会成为“推荐理由”。没有任何正向依据时明确返回探索，而不是编造相似关系。
   */
  fun reasonFor(
    repo: Repository,
    profile: RecommendationProfile,
    fallbackCategory: DiscoverCategory,
  ): RecommendationReason {
    val matchedTopic =
      repo.topics
        .asSequence()
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
        .mapNotNull { topic ->
          profile.topicWeights[topic]?.takeIf { it > 0.0 }?.let { weight -> topic to weight }
        }
        .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
        .firstOrNull()
        ?.first
    if (matchedTopic != null) return RecommendationReason.Topic(matchedTopic)

    val language = repo.language?.trim().orEmpty()
    if (language.isNotEmpty() && (profile.languageWeights[language.lowercase()] ?: 0.0) > 0.0) {
      return RecommendationReason.Language(language)
    }

    val type =
      if (fallbackCategory != DiscoverCategory.FOR_YOU) {
        fallbackCategory
      } else {
        // 只有已知分类 topic 的仓库才展示分类标签；这是仓库自身的事实，冷启动没有画像时也成立。
        // 若某一类在画像里有正权重，则优先显示权重更高的那个分类，避免多 topic 仓库贴错标签。
        val topics = repo.topics.mapTo(HashSet()) { it.trim().lowercase() }
        typeCategories()
          .filter { category ->
            val topic = FeedQueries.discoverTopic(category)
            topic != null && topic in topics
          }
          .maxWithOrNull(
            compareBy<DiscoverCategory> { profile.typeWeights[it] ?: 0.0 }.thenBy { -DiscoverCategory.entries.indexOf(it) },
          )
      }
    return type?.let(RecommendationReason::Category) ?: RecommendationReason.Explore
  }

  fun typeCategories(): List<DiscoverCategory> = listOf(
    DiscoverCategory.AI_TOOLS,
    DiscoverCategory.PRODUCTIVITY,
    DiscoverCategory.LIFESTYLE,
    DiscoverCategory.DESIGN,
    DiscoverCategory.DEVELOPMENT,
    DiscoverCategory.FUN,
  )

  private fun score(
    repo: Repository,
    profile: RecommendationProfile,
    now: Long,
    maxTopicWeight: Double,
    maxLanguageWeight: Double,
    penalized: Boolean,
  ): Double {
    val topicScore =
      if (maxTopicWeight > 0.0) {
        val raw = repo.topics.sumOf { profile.topicWeights[it.trim().lowercase()] ?: 0.0 }
        (raw / (maxTopicWeight * TOPIC_SATURATION)).coerceIn(0.0, 1.0)
      } else {
        0.0
      }
    val languageScore =
      if (maxLanguageWeight > 0.0) {
        val w = repo.language?.trim()?.lowercase()?.let { profile.languageWeights[it] } ?: 0.0
        (w / maxLanguageWeight).coerceIn(0.0, 1.0)
      } else {
        0.0
      }
    val qualityScore =
      (ln(1.0 + repo.stars.coerceAtLeast(0L)) / ln(1.0 + QUALITY_STAR_CAP)).coerceIn(0.0, 1.0)
    val freshnessScore =
      repo.pushedAt?.let { pushed ->
        val ageDays = ((now - pushed).coerceAtLeast(0L).toDouble() / 86_400_000.0)
        0.5.pow(ageDays / FRESHNESS_HALF_LIFE_DAYS)
      } ?: 0.0
    val base =
      if (profile.hasSignals) {
        topicScore * TOPIC_SCORE_WEIGHT +
          languageScore * LANGUAGE_SCORE_WEIGHT +
          qualityScore * QUALITY_SCORE_WEIGHT_WITH_PROFILE +
          freshnessScore * FRESHNESS_SCORE_WEIGHT_WITH_PROFILE
      } else {
        qualityScore * QUALITY_SCORE_WEIGHT_COLD + freshnessScore * FRESHNESS_SCORE_WEIGHT_COLD
      }
    return (base - if (penalized) REPEATED_SHOWN_PENALTY else 0.0).coerceIn(0.0, 1.0)
  }

  private fun topEntries(weights: Map<String, Double>, limit: Int): Map<String, Double> =
    weights.entries
      .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
      .take(limit)
      .associate { it.key to it.value }
}
