package com.gitnote.app.core.designsystem.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteIconMuted
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSurface

/**
 * 底部导航的四个主目的地。
 * 枚举名稳定：DISCOVER / HOT / LIBRARY / PROFILE。
 */
enum class MainTab(
  @param:StringRes val labelRes: Int,
  val icon: ImageVector,
  val selectedIcon: ImageVector,
) {
  DISCOVER(R.string.gn_tab_discover, GitNoteIcons.Discover, GitNoteIcons.DiscoverFilled),
  HOT(R.string.gn_tab_hot, GitNoteIcons.Hot, GitNoteIcons.HotFilled),
  LIBRARY(R.string.gn_tab_library, GitNoteIcons.Saved, GitNoteIcons.SavedFilled),
  PROFILE(R.string.gn_tab_profile, GitNoteIcons.Profile, GitNoteIcons.ProfileFilled),
}

/**
 * 仅图标的主底栏（V2 `.foot`，高 58dp）。
 *
 * - 选中项珊瑚红 + 填充图标，未选中项灰色 + 描边图标。
 * - 仅 LIBRARY 项显示“收藏或 Star 中有更新”的数量角标；`updateCount <= 0` 时不显示。
 *   打开详情标记已读后数量减 1，后续检测到新 commit/README 时再加 1。
 * - 每项可点击区域铺满，`selectable(role = Tab)` 提供选中语义；
 *   图标 contentDescription 为“收藏，8 项”这类完整语义标签。
 * - 通过 `navigationBarsPadding()` 适配手势导航条，背景色会延伸进系统导航区域。
 */
@Composable
fun BottomNavBar(
  selected: MainTab,
  updateCount: Int,
  onSelect: (MainTab) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.fillMaxWidth().background(GitNoteSurface).navigationBarsPadding(),
  ) {
    HorizontalDivider(color = GitNoteLine, thickness = 1.dp)
    Row(
      modifier = Modifier.fillMaxWidth().height(58.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      MainTab.entries.forEach { tab ->
        val isSelected = tab == selected
        val label = stringResource(tab.labelRes)
        val count = if (tab == MainTab.LIBRARY) updateCount.coerceAtLeast(0) else 0
        val badgeText =
          when {
            count <= 0 -> null
            count > 99 -> "99+"
            else -> count.toString()
          }
        val description =
          if (count > 0) stringResource(R.string.gn_tab_updates_with_count, label, count) else label
        Box(
          modifier =
            Modifier
              .weight(1f)
              .fillMaxHeight()
              .selectable(
                selected = isSelected,
                interactionSource = null,
                indication = ripple(bounded = false, radius = 22.dp),
                role = Role.Tab,
                onClick = { onSelect(tab) },
              ),
          contentAlignment = Alignment.Center,
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = if (isSelected) tab.selectedIcon else tab.icon,
              contentDescription = description,
              tint = if (isSelected) GitNoteRed else GitNoteIconMuted,
              modifier = Modifier.size(25.dp),
            )
            if (badgeText != null) {
              Box(
                modifier =
                  Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 6.dp, y = (-3).dp)
                    .defaultMinSize(minWidth = 17.dp, minHeight = 15.dp)
                    .border(width = 1.5.dp, color = GitNoteSurface, shape = RoundedCornerShape(percent = 50))
                    .background(GitNoteRed, RoundedCornerShape(percent = 50))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = badgeText,
                  color = Color.White,
                  fontSize = 9.sp,
                  lineHeight = 11.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                )
              }
            }
          }
        }
      }
    }
  }
}
