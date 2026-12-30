package com.gitnote.app.core.designsystem.components

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteIconFaint
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteRose
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 已选项按从左到右、从上到下的顺序保存。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryPickerDialog(
  title: String,
  selected: List<DiscoverCategory>,
  customTags: List<DiscoverCategory>,
  onAddCustomTag: suspend (DiscoverCategory) -> AppResult<Unit>,
  onTranslateTag: suspend (String) -> AppResult<String>,
  resetLabel: String,
  resetSelection: List<DiscoverCategory>,
  onDismiss: () -> Unit,
  onSave: (List<DiscoverCategory>) -> Unit,
  maxSelections: Int? = null,
  showPinnedRecommendation: Boolean = false,
  emptySelectionLabel: String? = null,
) {
  var draft by rememberSaveable(selected) { mutableStateOf(ArrayList(selected)) }
  var showAddTag by rememberSaveable { mutableStateOf(false) }
  val pinned = if (showPinnedRecommendation) listOf(DiscoverCategory.FOR_YOU) else emptyList()
  val catalog = DiscoverCategory.entries + customTags
  val available = catalog.filter { it != DiscoverCategory.FOR_YOU && it !in draft }
  val atLimit = maxSelections != null && draft.size >= maxSelections
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    modifier = Modifier.fillMaxHeight(0.86f),
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    sheetGesturesEnabled = false,
    containerColor = GitNoteSurface,
    dragHandle = null,
  ) {
    Column(Modifier.fillMaxHeight().padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 16.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), color = GitNoteInk, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        GitNoteIconButton(
          icon = GitNoteIcons.Close,
          contentDescription = stringResource(R.string.category_picker_cancel),
          onClick = onDismiss,
        )
      }
      Column(
        Modifier.weight(1f).fillMaxWidth()
          .verticalScroll(rememberScrollState(), overscrollEffect = null),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = if (maxSelections == null) {
              stringResource(R.string.category_picker_selected_title)
            } else {
              stringResource(R.string.category_picker_selected_count, draft.size, maxSelections)
            },
            modifier = Modifier.weight(1f),
            color = GitNoteInk,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
          )
          TextButton(
            onClick = { draft = ArrayList(resetSelection) },
            enabled = draft != resetSelection,
          ) {
            Text(resetLabel, color = if (draft == resetSelection) GitNoteMuted else GitNoteRed, fontSize = 13.sp)
          }
        }
        if (pinned.isEmpty() && draft.isEmpty()) {
          emptySelectionLabel?.let { PickerStatus(it, Modifier.padding(vertical = 10.dp)) }
        } else {
          CategoryGrid(
            categories = pinned + draft,
            onClick = { draft = ArrayList(draft - it) },
            onReorder = { categories -> draft = ArrayList(categories.drop(pinned.size)) },
          )
        }
        HorizontalDivider(Modifier.padding(top = 16.dp, bottom = 4.dp), color = GitNoteLine)
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            stringResource(R.string.category_picker_available_title),
            modifier = Modifier.weight(1f),
            color = GitNoteInk,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
          )
          IconTextButton(
            text = stringResource(R.string.category_picker_custom),
            icon = GitNoteIcons.Add,
            onClick = { showAddTag = true },
          )
        }
        Box(Modifier.height(6.dp))
        if (available.isEmpty()) {
          PickerStatus(stringResource(R.string.category_picker_all_selected), Modifier.padding(vertical = 9.dp))
        } else {
          CategoryGrid(available, enabled = !atLimit, onClick = { draft = ArrayList(draft + it) })
        }
        if (atLimit && available.isNotEmpty()) {
          PickerStatus(
            stringResource(R.string.category_picker_limit_hint, maxSelections),
            Modifier.padding(top = 8.dp),
          )
        }
      }
      PrimaryButton(
        text = stringResource(R.string.category_picker_save),
        onClick = { onSave(draft.toList()) },
        modifier = Modifier.padding(top = 19.dp),
      )
    }
  }
  if (showAddTag) {
    AddCustomTagDialog(
      catalog = catalog,
      onAdd = onAddCustomTag,
      onTranslate = onTranslateTag,
      onDismiss = { showAddTag = false },
      onAdded = { tag ->
        if (maxSelections == null || draft.size < maxSelections) draft = ArrayList(draft + tag)
        showAddTag = false
      },
    )
  }
}

@Composable
private fun AddCustomTagDialog(
  catalog: List<DiscoverCategory>,
  onAdd: suspend (DiscoverCategory) -> AppResult<Unit>,
  onTranslate: suspend (String) -> AppResult<String>,
  onDismiss: () -> Unit,
  onAdded: (DiscoverCategory) -> Unit,
) {
  var label by rememberSaveable { mutableStateOf("") }
  var topic by rememberSaveable { mutableStateOf("") }
  var error by rememberSaveable { mutableStateOf<Int?>(null) }
  var saving by remember { mutableStateOf(false) }
  var translating by remember { mutableStateOf(false) }
  val busy = saving || translating
  val scope = rememberCoroutineScope()
  AlertDialog(
    onDismissRequest = { if (!saving) onDismiss() },
    title = { Text(stringResource(R.string.category_picker_custom)) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState(), overscrollEffect = null)) {
        OutlinedTextField(
          value = label,
          onValueChange = {
            label = it.take(DiscoverCategory.MAX_LABEL_LENGTH)
            error = null
          },
          modifier = Modifier.fillMaxWidth(),
          label = { Text(stringResource(R.string.category_picker_custom_label)) },
          placeholder = { Text(stringResource(R.string.category_picker_custom_label_example)) },
          singleLine = true,
          enabled = !busy,
        )
        OutlinedTextField(
          value = topic,
          onValueChange = {
            topic = it.take(DiscoverCategory.MAX_TOPIC_LENGTH)
            error = null
          },
          modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
          label = { Text(stringResource(R.string.category_picker_custom_topic)) },
          placeholder = { Text("computer-vision") },
          supportingText = { Text(stringResource(error ?: R.string.category_picker_custom_topic_hint)) },
          isError = error != null,
          singleLine = true,
          enabled = !busy,
        )
        IconTextButton(
          text = stringResource(
            if (translating) R.string.category_picker_translating else R.string.category_picker_translate,
          ),
          icon = GitNoteIcons.Globe,
          enabled = !busy && label.isNotBlank(),
          onClick = {
            translating = true
            error = null
            scope.launch {
              try {
                when (val result = onTranslate(label)) {
                  is AppResult.Success -> topic = result.value
                  is AppResult.Failure -> {
                    val cause = result.error
                    error = when {
                      cause == AppError.NoAiKey -> R.string.category_picker_translate_missing_key
                      cause is AppError.Validation && cause.reason == AppError.LOCAL_TRANSLATION_PACK_MISSING ->
                        R.string.category_picker_translate_missing_pack
                      else -> R.string.category_picker_translate_failed
                    }
                  }
                }
              } finally {
                translating = false
              }
            }
          },
        )
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, enabled = !saving) {
        Text(stringResource(R.string.category_picker_cancel))
      }
    },
    confirmButton = {
      TextButton(
        enabled = !busy && label.isNotBlank() && topic.isNotBlank(),
        onClick = {
          val tag = DiscoverCategory.custom(label, topic)
          when {
            tag == null -> error = R.string.category_picker_invalid_topic
            catalog.any { it.topic == tag.topic } -> error = R.string.category_picker_duplicate_topic
            else -> {
              saving = true
              scope.launch {
                when (val result = onAdd(tag)) {
                  is AppResult.Success -> onAdded(tag)
                  is AppResult.Failure -> {
                    error = if (result.error is AppError.Validation) R.string.category_picker_duplicate_topic
                    else R.string.category_picker_create_failed
                    saving = false
                  }
                }
              }
            }
          }
        },
      ) { Text(stringResource(R.string.category_picker_custom_add)) }
    },
  )
}

@Composable
private fun PickerStatus(text: String, modifier: Modifier = Modifier) {
  Text(text, modifier, color = GitNoteMuted, fontSize = 12.sp, lineHeight = 17.sp)
}

private data class CategoryDrag(val category: DiscoverCategory, val origin: Int, val target: Int, val offset: Offset)

private fun List<DiscoverCategory>.moveCategory(from: Int, to: Int): List<DiscoverCategory> =
  if (from == to) this else toMutableList().apply { add(to, removeAt(from)) }

@Composable
private fun CategoryGrid(
  categories: List<DiscoverCategory>,
  onClick: (DiscoverCategory) -> Unit,
  enabled: Boolean = true,
  onReorder: ((List<DiscoverCategory>) -> Unit)? = null,
) {
  val haptic = LocalHapticFeedback.current
  val density = LocalDensity.current
  val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
  val currentCategories by rememberUpdatedState(categories)
  val currentOnReorder by rememberUpdatedState(onReorder)
  val firstMovable = if (categories.firstOrNull() == DiscoverCategory.FOR_YOU) 1 else 0
  val canReorder = onReorder != null && categories.size - firstMovable > 1
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val columns = when {
      maxWidth >= 340.dp && density.fontScale <= 1.1f -> 4
      maxWidth >= 245.dp && density.fontScale <= 1.3f -> 3
      else -> 2
    }
    val spacing = 7.dp
    val chipWidth = (maxWidth - spacing * (columns - 1)) / columns
    val chipHeight = 36.dp * density.fontScale.coerceAtLeast(1f)
    val rows = (categories.size + columns - 1) / columns
    val pitchX = with(density) { (chipWidth + spacing).toPx() }
    val pitchY = with(density) { (chipHeight + spacing).toPx() }
    var drag by remember(columns, pitchX, pitchY, categories) { mutableStateOf<CategoryDrag?>(null) }
    val sorted = drag?.let { categories.moveCategory(it.origin, it.target) } ?: categories

    Box(Modifier.fillMaxWidth().height(chipHeight * rows + spacing * (rows - 1))) {
      // 所有标签都在同一层，跨行移动时保留长按手势所在的节点。
      categories.forEachIndexed { originalIndex, category ->
        key(category) {
          val label = discoverCategoryLabel(category)
          val pinned = category == DiscoverCategory.FOR_YOU
          val activeDrag = drag?.takeIf { it.category == category }
          val slot = if (drag == null) originalIndex else sorted.indexOf(category)
          val position = if (activeDrag == null) {
            Offset((slot % columns) * pitchX, (slot / columns) * pitchY)
          } else {
            Offset((originalIndex % columns) * pitchX, (originalIndex / columns) * pitchY) + activeDrag.offset
          }
          val offset by animateIntOffsetAsState(
            targetValue = IntOffset(position.x.roundToInt(), position.y.roundToInt()),
            animationSpec = if (activeDrag == null) tween(150) else snap(),
            label = "categoryPosition",
          )
          val action = stringResource(
            if (onReorder != null) R.string.category_picker_remove else R.string.category_picker_add,
            label,
          )
          val reorderActions = buildList {
            if (onReorder != null && !pinned) {
              if (originalIndex > firstMovable) {
                add(CustomAccessibilityAction(stringResource(R.string.category_picker_move_earlier, label)) {
                  onReorder(categories.moveCategory(originalIndex, originalIndex - 1))
                  true
                })
              }
              if (originalIndex < categories.lastIndex) {
                add(CustomAccessibilityAction(stringResource(R.string.category_picker_move_later, label)) {
                  onReorder(categories.moveCategory(originalIndex, originalIndex + 1))
                  true
                })
              }
            }
          }
          val dragGesture = if (canReorder && !pinned) {
            Modifier.pointerInput(category, columns, pitchX, pitchY, direction, firstMovable) {
              detectDragGesturesAfterLongPress(
                onDragStart = {
                  val index = currentCategories.indexOf(category)
                  if (index >= firstMovable) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag = CategoryDrag(category, index, index, Offset.Zero)
                  }
                },
                onDrag = { change, amount ->
                  change.consume()
                  drag?.let { current ->
                    val movement = current.offset + Offset(amount.x * direction, amount.y)
                    val column = (current.origin % columns + movement.x / pitchX).roundToInt().coerceIn(0, columns - 1)
                    val row = (current.origin / columns + movement.y / pitchY).roundToInt().coerceAtLeast(0)
                    val target = (row * columns + column).coerceIn(firstMovable, currentCategories.lastIndex)
                    drag = current.copy(target = target, offset = movement)
                  }
                },
                onDragEnd = {
                  drag?.let { current ->
                    currentOnReorder?.invoke(currentCategories.moveCategory(current.origin, current.target))
                  }
                  drag = null
                },
                onDragCancel = { drag = null },
              )
            }
          } else {
            Modifier
          }
          val shape = RoundedCornerShape(8.dp)
          val clickModifier = if (pinned) {
            val description = stringResource(R.string.category_picker_pinned)
            Modifier.semantics(mergeDescendants = true) { contentDescription = description }
          } else {
            Modifier.clickable(enabled = enabled, role = Role.Button, onClickLabel = action) {
              if (drag == null) onClick(category)
            }
          }
          Box(
            modifier = Modifier
              .offset { offset }
              .width(chipWidth)
              .height(chipHeight)
              .zIndex(if (activeDrag == null) 0f else 1f)
              .shadow(if (activeDrag == null) 0.dp else 5.dp, shape)
              .clip(shape)
              .background(if (onReorder != null && !pinned) GitNoteRose else GitNoteSoft)
              .then(dragGesture)
              .then(clickModifier)
              .semantics { customActions = reorderActions }
              .padding(horizontal = 6.dp),
          ) {
            Icon(
              imageVector = when {
                pinned -> GitNoteIcons.Lock
                onReorder != null -> GitNoteIcons.Close
                else -> GitNoteIcons.Add
              },
              contentDescription = null,
              tint = if (onReorder != null && !pinned) GitNoteRed else GitNoteIconFaint,
              modifier = Modifier.align(Alignment.CenterEnd).size(12.dp),
            )
            Text(
              text = label,
              color = if (enabled) GitNoteInk else GitNoteIconFaint,
              fontSize = 12.sp,
              lineHeight = 14.sp,
              fontWeight = FontWeight.Medium,
              textAlign = TextAlign.Center,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.align(Alignment.Center).fillMaxWidth().padding(end = 13.dp),
            )
          }
        }
      }
    }
  }
}
