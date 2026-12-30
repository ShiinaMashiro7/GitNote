package com.gitnote.app.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteDisabledAlpha
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteRose
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface

/**
 * 主按钮：珊瑚红、全宽、胶囊圆角、白字。
 *
 * - `loading = true` 时展示 18dp 进度圈并禁用点击，避免重复提交。
 * - 按钮高度不小于 48dp，宽度铺满父容器（`Modifier.weight` 等父级约束同样生效）。
 */
@Composable
fun PrimaryButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  loading: Boolean = false,
) {
  val loadingDescription = stringResource(R.string.gn_state_loading)
  val active = enabled && !loading
  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .clip(RoundedCornerShape(30.dp))
        .background(if (enabled) GitNoteRed else GitNoteRed.copy(alpha = GitNoteDisabledAlpha))
        .clickable(
          interactionSource = null,
          indication = ripple(color = Color.White),
          enabled = active,
          role = Role.Button,
          onClick = onClick,
        )
        .then(
          if (loading) {
            Modifier.semantics {
              stateDescription = loadingDescription
              disabled()
            }
          } else {
            Modifier
          },
        )
        .padding(horizontal = 18.dp, vertical = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (loading) {
        CircularProgressIndicator(
          modifier = Modifier.size(18.dp),
          color = Color.White,
          strokeWidth = 2.dp,
        )
        Spacer(Modifier.width(8.dp))
      }
      Text(
        text = text,
        color = Color.White.copy(alpha = if (enabled) 1f else 0.85f),
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/**
 * 次按钮：浅灰底、墨色文字，用于“连接 GitHub”“以游客身份开始”等次级操作。
 * 与 [PrimaryButton] 等宽等高，胶囊圆角。
 */
@Composable
fun SecondaryButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .clip(RoundedCornerShape(30.dp))
        .background(GitNoteSoft.copy(alpha = if (enabled) 1f else 0.6f))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 18.dp, vertical = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      color = GitNoteInk.copy(alpha = if (enabled) 1f else GitNoteDisabledAlpha),
      fontSize = 15.sp,
      lineHeight = 20.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/** [PillTab] 的两种 V2 形态：胶囊筛选 chip 与下划线页签。 */
enum class PillTabStyle {
  /** 浅灰底胶囊（未选中）/ 浅珊瑚底珊瑚字（选中），用于分类、时间、来源筛选。 */
  PILL,

  /** 顶部大字号下划线页签，底部 3.5dp 珊瑚红线，用于主页面 tab 行。 */
  UNDERLINE,
}

/**
 * 胶囊或下划线页签，语义角色为 Tab（自带 selected 状态）。
 *
 * @param badge 非空且大于 0 时在文字右侧显示计数。
 * @param style 默认胶囊样式；tab 行传 [PillTabStyle.UNDERLINE]。
 */
@Composable
fun PillTab(
  text: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  badge: Int? = null,
  style: PillTabStyle = PillTabStyle.PILL,
) {
  val badgeText = badge?.takeIf { it > 0 }?.toString()
  when (style) {
    PillTabStyle.PILL -> {
      val shape = RoundedCornerShape(20.dp)
      val container = if (selected) GitNoteRose else GitNoteSoft
      val content = if (selected) GitNoteRed else Color(0xFF60616C)
      Row(
        modifier =
          modifier
            .heightIn(min = 34.dp)
            .clip(shape)
            .background(container)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
      ) {
        Text(
          text = text,
          color = content,
          fontSize = 13.sp,
          lineHeight = 18.sp,
          fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
          maxLines = 1,
        )
        if (badgeText != null) {
          Spacer(Modifier.width(4.dp))
          Text(
            text = badgeText,
            color = content.copy(alpha = 0.75f),
            fontSize = 11.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
          )
        }
      }
    }

    PillTabStyle.UNDERLINE -> {
      Column(
        modifier =
          modifier
            .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Row(
          modifier = Modifier.heightIn(min = 46.dp).padding(top = 6.dp, bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = text,
            color = if (selected) GitNoteInk else Color(0xFF646671),
            fontSize = if (selected) 18.sp else 16.sp,
            lineHeight = 24.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
          )
          if (badgeText != null) {
            Spacer(Modifier.width(4.dp))
            Text(
              text = badgeText,
              color = if (selected) GitNoteInk else Color(0xFF888995),
              fontSize = 12.sp,
              lineHeight = 16.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
            )
          }
        }
        Box(
          modifier =
            Modifier
              .width(if (selected) 23.dp else 0.dp)
              .height(3.5.dp)
              .clip(RoundedCornerShape(4.dp))
              .background(if (selected) GitNoteRed else Color.Transparent),
        )
      }
    }
  }
}

/**
 * 通用胶囊标签（筛选 chip、分类标签、状态标签）。
 * 传入 [onClick] 时按 Tab 语义可选中；不传则为纯展示。
 */
@Composable
fun Pill(
  text: String,
  modifier: Modifier = Modifier,
  selected: Boolean = false,
  onClick: (() -> Unit)? = null,
  leadingIcon: ImageVector? = null,
  containerColor: Color? = null,
  contentColor: Color? = null,
) {
  val background = containerColor ?: if (selected) GitNoteRose else GitNoteSoft
  val foreground = contentColor ?: if (selected) GitNoteRed else Color(0xFF60616C)
  val shape = RoundedCornerShape(18.dp)
  Row(
    modifier =
      modifier
        .heightIn(min = 32.dp)
        .clip(shape)
        .background(background)
        .then(
          if (onClick != null) {
            Modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick)
          } else {
            Modifier
          },
        )
        .padding(horizontal = 12.dp, vertical = 7.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    if (leadingIcon != null) {
      Icon(
        imageVector = leadingIcon,
        contentDescription = null,
        tint = foreground,
        modifier = Modifier.size(14.dp),
      )
      Spacer(Modifier.width(5.dp))
    }
    Text(
      text = text,
      color = foreground,
      fontSize = 13.sp,
      lineHeight = 18.sp,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
    )
  }
}

/** 小型标签：用于卡片/详情里的短元信息（如“新提交”、语言标签）。 */
@Composable
fun Tag(
  text: String,
  modifier: Modifier = Modifier,
  containerColor: Color = GitNoteSoft,
  contentColor: Color = GitNoteMuted,
) {
  Box(
    modifier =
      modifier
        .clip(RoundedCornerShape(6.dp))
        .background(containerColor)
        .padding(horizontal = 6.dp, vertical = 2.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      color = contentColor,
      fontSize = 11.sp,
      lineHeight = 16.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
    )
  }
}

/** 1dp 细分隔线（默认 V2 的 GitNoteLine 颜色）。 */
@Composable
fun DividerLine(
  modifier: Modifier = Modifier,
  color: Color = GitNoteLine,
  thickness: Dp = 1.dp,
) {
  HorizontalDivider(modifier = modifier, thickness = thickness, color = color)
}

/**
 * 图标 + 文字的轻量按钮，用于“AI 速览”“重试”“复制”等次级入口。
 * 默认透明底、珊瑚红前景；可通过 [containerColor] 提供胶囊底色。
 */
@Composable
fun IconTextButton(
  text: String,
  icon: ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  tint: Color = GitNoteRed,
  containerColor: Color? = null,
  contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
) {
  val effectiveTint = tint.copy(alpha = if (enabled) 1f else GitNoteDisabledAlpha)
  Row(
    modifier =
      modifier
        .heightIn(min = 32.dp)
        .clip(RoundedCornerShape(20.dp))
        .then(if (containerColor != null) Modifier.background(containerColor) else Modifier)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(contentPadding),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = effectiveTint,
      modifier = Modifier.size(15.dp),
    )
    Spacer(Modifier.width(5.dp))
    Text(
      text = text,
      color = effectiveTint,
      fontSize = 12.5.sp,
      lineHeight = 17.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
  }
}

/**
 * 纯图标按钮，44dp 圆形点击区并带默认水波纹。
 * 用于顶栏返回/更多/搜索等图标入口，保证无障碍标签来自参数。
 */
@Composable
fun GitNoteIconButton(
  icon: ImageVector,
  contentDescription: String?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  tint: Color = GitNoteInk,
  containerColor: Color = Color.Transparent,
  iconSize: Dp = 22.dp,
  buttonSize: Dp = 44.dp,
) {
  Box(
    modifier =
      modifier
        .size(buttonSize)
        .clip(RoundedCornerShape(percent = 50))
        .background(containerColor)
        .clickable(
          interactionSource = null,
          indication = ripple(bounded = false, radius = buttonSize / 2),
          enabled = enabled,
          role = Role.Button,
          onClick = onClick,
        ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = tint.copy(alpha = if (enabled) 1f else GitNoteDisabledAlpha),
      modifier = Modifier.size(iconSize),
    )
  }
}

/**
 * 分区标题行：左侧标题与可选副标题，右侧为文字操作或自定义 trailing 内容。
 */
@Composable
fun SectionHeader(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
  trailing: (@Composable RowScope.() -> Unit)? = null,
) {
  Row(
    modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        color = GitNoteInk,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (!subtitle.isNullOrBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
          text = subtitle,
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 18.sp,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    if (actionLabel != null && onAction != null) {
      Spacer(Modifier.width(8.dp))
      Text(
        text = actionLabel,
        color = GitNoteRed,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier =
          Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onAction)
            .padding(horizontal = 6.dp, vertical = 6.dp),
      )
    }
    if (trailing != null) {
      Spacer(Modifier.width(8.dp))
      trailing()
    }
  }
}

/**
 * 页面顶栏（V2 `.titlebar`）：56dp 以内、可选返回箭头、标题 + 右侧 actions。
 *
 * 用法：
 * ```kotlin
 * ScreenTopBar(title = "项目详情", onBack = onBack) {
 *   GitNoteIconButton(GitNoteIcons.More, stringResource(R.string.gn_action_more), onMore)
 * }
 * ```
 */
@Composable
fun ScreenTopBar(
  title: String,
  onBack: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  showDivider: Boolean = false,
  actions: @Composable RowScope.() -> Unit = {},
) {
  Column(modifier = modifier.fillMaxWidth().background(GitNoteSurface)) {
    Row(
      modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 2.dp, end = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (onBack != null) {
        GitNoteIconButton(
          icon = GitNoteIcons.Back,
          contentDescription = stringResource(R.string.gn_action_back),
          onClick = onBack,
          tint = GitNoteInk,
        )
      } else {
        Spacer(Modifier.width(12.dp))
      }
      Text(
        text = title,
        color = GitNoteInk,
        fontSize = 17.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
      )
      Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
    if (showDivider) {
      DividerLine()
    }
  }
}
