package com.gitnote.app.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.gitnote.app.R
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteBody
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteRose
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import kotlin.math.roundToInt

/**
 * 主页“编辑频道”和设置“喜好设置”共用的上下穿梭框对话框。
 *
 * - 上半区“已选”：一个一个的标签，按当前数组顺序竖排；点击标签移回下方待选区；
 *   按住标签拖动可以调整顺序（松手即生效，点保存后持久化）；
 * - 下半区“可添加”：未选标签竖排，点击移到上方末尾；达到 [maxSelections] 后整块置灰不可点；
 * - [resetSelection] 只填入当前草稿，用户点“保存”后才真正生效；[emptySelectionLabel] 说明空选择含义。
 *
 * 两处入口（主页频道 / 设置喜好）共用这一组件，但各自传入独立的数组和保存回调；
 * 去重、过滤“推荐”、数量上限等最终校验仍由仓库层/存储层再执行一次。
 */
@Composable
fun CategoryPickerDialog(
  title: String,
  description: String,
  selected: List<DiscoverCategory>,
  maxSelections: Int,
  resetLabel: String,
  resetSelection: List<DiscoverCategory>,
  emptySelectionLabel: String,
  onDismiss: () -> Unit,
  onSave: (List<DiscoverCategory>) -> Unit,
) {
  var pending by remember(selected) { mutableStateOf(selected.take(maxSelections)) }
  val haptic = LocalHapticFeedback.current
  val density = LocalDensity.current
  val rowHeight = 46.dp
  val rowSpacing = 8.dp
  val pitchPx = with(density) { (rowHeight + rowSpacing).toPx() }
  var dragging by remember { mutableStateOf<DiscoverCategory?>(null) }
  var dragOffset by remember { mutableStateOf(0f) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = GitNoteSurface,
    shape = RoundedCornerShape(20.dp),
    title = {
      Text(
        text = title,
        color = GitNoteInk,
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = description,
          color = GitNoteBody,
          fontSize = 13.5.sp,
          lineHeight = 20.sp,
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = stringResource(R.string.category_picker_selected_count, pending.size, maxSelections),
            color = GitNoteInk,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
          )
          TextButton(
            onClick = { pending = resetSelection.take(maxSelections) },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
          ) {
            Text(
              text = resetLabel,
              color = GitNoteMuted,
              fontSize = 12.5.sp,
              fontWeight = FontWeight.Medium,
            )
          }
        }
        if (pending.isEmpty()) {
          Text(
            text = emptySelectionLabel,
            color = GitNoteMuted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
          )
        } else {
          if (pending.size > 1) {
            Text(
              text = stringResource(R.string.category_picker_drag_hint),
              color = GitNoteMuted,
              fontSize = 11.5.sp,
              lineHeight = 16.sp,
            )
            Spacer(Modifier.height(6.dp))
          }
          Column(verticalArrangement = Arrangement.spacedBy(rowSpacing)) {
            pending.forEach { category ->
              val isDragging = dragging == category
              val label = discoverCategoryLabel(category)
              Row(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragging) dragOffset else 0f }
                    .then(
                      if (isDragging) {
                        Modifier.shadow(6.dp, RoundedCornerShape(12.dp), clip = false)
                      } else {
                        Modifier
                      },
                    )
                    .height(rowHeight)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isDragging) GitNoteRose else GitNoteSoft)
                    .pointerInput(category) {
                      detectDragGesturesAfterLongPress(
                        onDragStart = {
                          haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                          dragging = category
                          dragOffset = 0f
                        },
                        onDrag = { change, dragAmount ->
                          change.consume()
                          if (dragging != category) {
                            dragging = category
                            dragOffset = 0f
                          }
                          dragOffset += dragAmount.y
                          val from = pending.indexOf(category)
                          if (from >= 0) {
                            val steps = (dragOffset / pitchPx).roundToInt()
                            if (steps != 0) {
                              val to = (from + steps).coerceIn(0, pending.lastIndex)
                              if (to != from) {
                                pending =
                                  pending.toMutableList().also {
                                    it.removeAt(from)
                                    it.add(to, category)
                                  }
                                // 只扣掉实际跨过的行距；剩余偏移继续跟手，避免拖动时跳动。
                                dragOffset -= (to - from) * pitchPx
                              }
                            }
                          }
                        },
                        onDragEnd = {
                          dragging = null
                          dragOffset = 0f
                        },
                        onDragCancel = {
                          dragging = null
                          dragOffset = 0f
                        },
                      )
                    }
                    .clickable(
                      role = Role.Button,
                      onClickLabel = stringResource(R.string.category_picker_remove, label),
                    ) {
                      pending = pending.filterNot { it == category }
                    }
                    .padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = label,
                  color = GitNoteInk,
                  fontSize = 14.sp,
                  lineHeight = 20.sp,
                  fontWeight = FontWeight.Medium,
                  modifier = Modifier.weight(1f),
                )
                Icon(
                  imageVector = GitNoteIcons.More,
                  contentDescription = null,
                  tint = GitNoteMuted,
                  modifier = Modifier.padding(start = 6.dp).size(16.dp),
                )
              }
            }
          }
        }
        Spacer(Modifier.height(12.dp))
        Text(
          text = stringResource(R.string.category_picker_available_title),
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 17.sp,
          fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        val atLimit = pending.size >= maxSelections
        val available = DiscoverCategory.entries.filter { it != DiscoverCategory.FOR_YOU && it !in pending }
        if (available.isEmpty()) {
          Text(
            text = stringResource(R.string.category_picker_all_selected),
            color = GitNoteMuted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
          )
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(rowSpacing)) {
            available.forEach { category ->
              val label = discoverCategoryLabel(category)
              Row(
                modifier =
                  Modifier
                    .fillMaxWidth()
                    .height(rowHeight)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GitNoteSoft)
                    .alpha(if (atLimit) 0.4f else 1f)
                    .clickable(
                      enabled = !atLimit,
                      role = Role.Button,
                      onClickLabel = stringResource(R.string.category_picker_add, label),
                    ) {
                      pending = pending + category
                    }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = label,
                  color = GitNoteInk,
                  fontSize = 14.sp,
                  lineHeight = 20.sp,
                  fontWeight = FontWeight.Medium,
                  modifier = Modifier.weight(1f),
                )
                Text(
                  text = stringResource(R.string.category_picker_add_action),
                  color = if (atLimit) GitNoteMuted else GitNoteRed,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Medium,
                )
              }
            }
          }
        }
        if (atLimit) {
          Spacer(Modifier.height(8.dp))
          Text(
            text = stringResource(R.string.category_picker_limit_hint, maxSelections),
            color = GitNoteMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
          )
        }
      }
    },
    confirmButton = {
      TextButton(
        onClick = { onSave(pending) },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
      ) {
        Text(
          text = stringResource(R.string.category_picker_save),
          color = GitNoteRed,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
        )
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
      ) {
        Text(
          text = stringResource(R.string.category_picker_cancel),
          color = GitNoteMuted,
          fontSize = 14.sp,
        )
      }
    },
  )
}
