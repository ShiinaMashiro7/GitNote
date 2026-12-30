package com.gitnote.app.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.designsystem.theme.GitNoteIndigo
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoDeep
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.model.RecommendationReason

/**
 * 推荐卡片封面上的理由标签。浅色底与“有更新”徽标一致，强调色使用应用的靛蓝，
 * 文案只复述仓库层给出的真实依据（主题 / 语言 / 所属分类 / 探索）。
 */
@Composable
internal fun RecommendationReasonBadge(
  reason: RecommendationReason,
  modifier: Modifier = Modifier,
) {
  val label = recommendationReasonLabel(reason)
  Row(
    modifier =
      modifier
        .widthIn(max = 116.dp)
        .clip(RoundedCornerShape(20.dp))
        .background(GitNoteSurface.copy(alpha = 0.94f))
        .padding(horizontal = 8.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(5.dp).clip(CircleShape).background(GitNoteIndigo))
    Spacer(Modifier.width(4.dp))
    Text(
      text = label,
      color = GitNoteIndigoDeep,
      fontSize = 10.5.sp,
      lineHeight = 14.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/** 把结构化理由映射成资源和主题里的中文展示名。 */
@Composable
private fun recommendationReasonLabel(reason: RecommendationReason): String =
  when (reason) {
    is RecommendationReason.Topic ->
      stringResource(R.string.feed_recommend_reason_topic, topicDisplayName(reason.topic))
    is RecommendationReason.Language ->
      stringResource(R.string.feed_recommend_reason_language, languageDisplayName(reason.language))
    is RecommendationReason.Category -> categoryDisplayName(reason.category)
    RecommendationReason.Explore -> stringResource(R.string.feed_recommend_reason_explore)
  }

@Composable
private fun categoryDisplayName(category: DiscoverCategory): String =
  stringResource(
    when (category) {
      DiscoverCategory.FOR_YOU -> R.string.feed_category_for_you
      DiscoverCategory.AI_TOOLS -> R.string.feed_category_ai_tools
      DiscoverCategory.PRODUCTIVITY -> R.string.feed_category_productivity
      DiscoverCategory.LIFESTYLE -> R.string.feed_category_lifestyle
      DiscoverCategory.DESIGN -> R.string.feed_category_design
      DiscoverCategory.DEVELOPMENT -> R.string.feed_category_development
      DiscoverCategory.FUN -> R.string.feed_category_fun
    },
  )

/** GitHub topic 全是小写英文；展示时只翻译常见词，其余保留可读形式。 */
private fun topicDisplayName(topic: String): String =
  when (val normalized = topic.trim().lowercase()) {
    "ai" -> "AI"
    "llm" -> "大模型"
    "machine-learning" -> "机器学习"
    "deep-learning" -> "深度学习"
    "android" -> "Android"
    "kotlin" -> "Kotlin"
    "developer-tools" -> "开发者工具"
    "productivity" -> "效率"
    "lifestyle" -> "生活方式"
    "design" -> "设计"
    "fun" -> "趣味"
    "open-source" -> "开源"
    "web" -> "Web"
    else -> normalized.replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() }
  }

/** 语言展示沿用 GitHub 返回的原始大小写，避免把 JavaScript、C++ 等改成错误形式。 */
private fun languageDisplayName(language: String): String = language.trim().ifEmpty { "—" }
