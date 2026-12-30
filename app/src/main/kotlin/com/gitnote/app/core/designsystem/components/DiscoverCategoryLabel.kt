package com.gitnote.app.core.designsystem.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.gitnote.app.R
import com.gitnote.app.core.common.DiscoverCategory

/** 6 个内置类型在发现页和设置里的统一中文展示名。 */
@Composable
fun discoverCategoryLabel(category: DiscoverCategory): String =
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
