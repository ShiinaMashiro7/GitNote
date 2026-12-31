package com.gitnote.app.core.designsystem.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * GitNote V2 内置图标集。
 *
 * 路径主要取自 `design/v2/prototype/app.js` 的 SVG path；GitHub、History、Settings
 * 使用 Material/Octicon 的公开路径。图标本身以不透明黑色填充/描边构造，
 * 由 Material3 `Icon(imageVector = ..., tint = ...)` 的 tint 统一上色：
 *
 * ```kotlin
 * Icon(imageVector = GitNoteIcons.Search, contentDescription = "搜索", tint = GitNoteInk)
 * ```
 *
 * 命名约定：无后缀为描边（outline）版本；`*Filled` 为选中/填充版本。
 * 所有 ImageVector 均用 `by lazy` 缓存，可安全在任意 Composable 中复用。
 */
object GitNoteIcons {

  // ---- 底部主导航 ----
  /** 发现（指南针）。 */
  val Discover: ImageVector by lazy {
    strokeIcon("Discover", "M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0 M16.7 7.3l-3 6.4-6.4 3 3-6.4Z")
  }

  /** 发现 · 选中态。 */
  val DiscoverFilled: ImageVector by lazy {
    strokeIcon("DiscoverFilled", "M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0 M16.7 7.3l-3 6.4-6.4 3 3-6.4Z", fill = true)
  }

  /** 热门（火焰）。 */
  val Hot: ImageVector by lazy {
    strokeIcon(
      "Hot",
      "M12 22c-5 0-8-3.4-8-8 0-3.9 3.2-6.2 3.2-6.2s0 2.1 1.9 2.9C12.5 8 12 2 12 2s6 3.6 7.6 9.4C21.4 18 17.3 22 12 22Z M12 21c-4.9-1.5-2.7-5.4.4-8.1.4 2.2 4.8 5.5-.4 8.1Z",
    )
  }

  /** 热门 · 选中态。 */
  val HotFilled: ImageVector by lazy {
    strokeIcon(
      "HotFilled",
      "M12 22c-5 0-8-3.4-8-8 0-3.9 3.2-6.2 3.2-6.2s0 2.1 1.9 2.9C12.5 8 12 2 12 2s6 3.6 7.6 9.4C21.4 18 17.3 22 12 22Z M12 21c-4.9-1.5-2.7-5.4.4-8.1.4 2.2 4.8 5.5-.4 8.1Z",
      fill = true,
    )
  }

  // ---- 书签 / 收藏 ----
  /** 书签（描边）。 */
  val Saved: ImageVector by lazy {
    strokeIcon("Saved", "M5 5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16l-7-4.8L5 21Z")
  }

  /** 书签（填充，已收藏）。 */
  val SavedFilled: ImageVector by lazy {
    strokeIcon("SavedFilled", "M5 5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16l-7-4.8L5 21Z", fill = true)
  }

  // ---- 我的 / 用户 ----
  /** 我的（用户轮廓）。 */
  val Profile: ImageVector by lazy {
    strokeIcon("Profile", "M16.5 7.5a4.5 4.5 0 1 1-9 0 4.5 4.5 0 1 1 9 0 M4 21a8 6.5 0 0 1 16 0")
  }

  /** 我的 · 选中态。 */
  val ProfileFilled: ImageVector by lazy {
    strokeIcon("ProfileFilled", "M16.5 7.5a4.5 4.5 0 1 1-9 0 4.5 4.5 0 1 1 9 0 M4 21a8 6.5 0 0 1 16 0", fill = true)
  }

  // ---- 星标 ----
  /** Star（描边）。 */
  val Star: ImageVector by lazy {
    strokeIcon("Star", "m12 2 3 6.5 7 1-5.1 5 1.2 7-6.1-3.4-6.2 3.4 1.2-7-5-5 7-1Z")
  }

  /** Star（填充，已 Star）。 */
  val StarFilled: ImageVector by lazy {
    strokeIcon("StarFilled", "m12 2 3 6.5 7 1-5.1 5 1.2 7-6.1-3.4-6.2 3.4 1.2-7-5-5 7-1Z", fill = true)
  }

  // ---- AI ----
  /** AI 星芒（用于 AI 速览入口）。 */
  val Ai: ImageVector by lazy {
    strokeIcon(
      "Ai",
      "M10 3c1.2 6.2 2.8 7.8 9 9-6.2 1.2-7.8 2.8-9 9-1.2-6.2-2.8-7.8-9-9 6.2-1.2 7.8-2.8 9-9Z M19 1v6m-3-3h6m-2 13v5m-2.5-2.5h5",
      fill = true,
    )
  }

  // ---- 导航与操作 ----
  /** 搜索。 */
  val Search: ImageVector by lazy {
    strokeIcon("Search", "M18.3 10.5a7.9 7.9 0 1 1-15.8 0 7.9 7.9 0 0 1 15.8 0 M16.4 16.4l5 5")
  }

  /** 频道菜单。 */
  val Menu: ImageVector by lazy {
    strokeIcon("Menu", "M4 6h16 M4 12h12 M4 18h8")
  }

  /** 添加。 */
  val Add: ImageVector by lazy {
    strokeIcon("Add", "M12 5v14 M5 12h14")
  }

  /** 返回（左箭头）。 */
  val Back: ImageVector by lazy {
    strokeIcon("Back", "m15.6 4-8 8 8 8")
  }

  /** 下一步（右箭头）。 */
  val Next: ImageVector by lazy {
    strokeIcon("Next", "m9 5 7 7-7 7")
  }

  /** 关闭 / 清除输入。 */
  val Close: ImageVector by lazy {
    strokeIcon("Close", "M6 6l12 12M6 18 18 6")
  }

  /** 更多操作（横向三点）。 */
  val More: ImageVector by lazy {
    strokeIcon("More", "M4 12h.3m7.5 0h.3m7.5 0h.3", strokeWidth = 3.3f)
  }

  /** 排序（双向箭头）。 */
  val Sort: ImageVector by lazy {
    strokeIcon("Sort", "M7 20V4M3 8l4-4 4 4m6-4v16m4-4-4 4-4-4")
  }

  /** 升序箭头。 */
  val ArrowUp: ImageVector by lazy {
    strokeIcon("ArrowUp", "M12 20V4m-6 6 6-6 6 6")
  }

  /** 降序箭头。 */
  val ArrowDown: ImageVector by lazy {
    strokeIcon("ArrowDown", "M12 4v16m-6-6 6 6 6-6")
  }

  /** 下载。 */
  val Download: ImageVector by lazy {
    strokeIcon("Download", "M12 3v12m-5-5 5 5 5-5M5 21h14")
  }

  /** 筛选（漏斗）。 */
  val Filter: ImageVector by lazy {
    strokeIcon("Filter", "M3 5h18l-7 8v6l-4 2v-8Z")
  }

  /** 勾选。 */
  val Check: ImageVector by lazy {
    strokeIcon("Check", "m4 12 5 5L20 6")
  }

  /** 复制。 */
  val Copy: ImageVector by lazy {
    strokeIcon("Copy", "M9 9h12v12H9zM5 15H3V3h12v2")
  }

  /** 时钟（最近/历史时间）。 */
  val Clock: ImageVector by lazy {
    strokeIcon("Clock", "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M12 6v6l4 2")
  }

  /** 刷新 / 重试。 */
  val Refresh: ImageVector by lazy {
    strokeIcon("Refresh", "M21 4v6h-6m5.4-.6a8.8 8.8 0 1 0-.25 6")
  }

  /** 警告 / 可能过期。 */
  val Warning: ImageVector by lazy {
    strokeIcon("Warning", "M12 3 2.5 20h19L12 3zM12 9v5m0 3v.5")
  }

  /** 删除 / 清空。 */
  val Trash: ImageVector by lazy {
    strokeIcon("Trash", "M3 6h18M9 6V3h6v3M5.2 6l1 15h11.6l1-15M10 10v7m4-7v7")
  }

  /** 隐藏 / 不可见。 */
  val Hide: ImageVector by lazy {
    strokeIcon("Hide", "M2 12q10-16 20 0-10 16-20 0M3 3l18 18M9 12a3 3 0 0 0 3 3m3-3a3 3 0 0 0-3-3")
  }

  /** [Hide] 的别名，语义更贴近“可见性关闭”。 */
  val VisibilityOff: ImageVector
    get() = Hide

  /** 版本库分支。 */
  val Branch: ImageVector by lazy {
    strokeIcon(
      "Branch",
      "M7 8v8m0-3q10 0 10-5M4 5a3 3 0 1 1 6 0 3 3 0 1 1-6 0m10 0a3 3 0 1 1 6 0 3 3 0 1 1-6 0M4 19a3 3 0 1 1 6 0 3 3 0 1 1-6 0",
    )
  }

  /** 归档 / 清理缓存。 */
  val Archive: ImageVector by lazy {
    strokeIcon("Archive", "M3 4h18v5H3zM5 9v12h14V9m-9 4h4")
  }

  /** 锁（隐私、Key 配置）。 */
  val Lock: ImageVector by lazy {
    strokeIcon("Lock", "M4.5 10h15v11h-15Z M8 10V7a4 4 0 0 1 8 0v3")
  }

  /** 外部链接。 */
  val Link: ImageVector by lazy {
    strokeIcon("Link", "M14 3h7v7M12 12l9-9M9 5H4v15h15v-5")
  }

  /** 设备码授权。 */
  val Device: ImageVector by lazy {
    strokeIcon("Device", "M6 2h12v20H6Zm5 17h2")
  }

  /** 离线（Wi-Fi 关闭）。 */
  val Offline: ImageVector by lazy {
    strokeIcon(
      "Offline",
      "M3 3l18 18M2 9l3-2m3-2q8-2 14 4M6 13q2-2 5-2m-1 6q2-2 4 0M12 20h.1",
    )
  }

  /** Wi-Fi（在线）。 */
  val Wifi: ImageVector by lazy {
    strokeIcon("Wifi", "M2 9q10-9 20 0M6 13q6-6 12 0M10 17q2-2 4 0M12 20h.1")
  }

  /** 网格 / 视图切换。 */
  val Grid: ImageVector by lazy {
    strokeIcon("Grid", "M4 4h6v6H4zm10 0h6v6h-6zm0 10h6v6h-6zM4 14h6v6H4z")
  }

  /** 语言 / 站点。 */
  val Globe: ImageVector by lazy {
    strokeIcon(
      "Globe",
      "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M2 12h20M12 2q-8 10 0 20 8-10 0-20",
    )
  }

  /** 最近看过（历史记录，实心）。 */
  val History: ImageVector by lazy {
    filledIcon(
      "History",
      "M13 3c-4.97 0-9 4.03-9 9H1l3.89 3.89.07.14L9 12H6c0-3.87 3.13-7 7-7s7 3.13 7 7-3.13 7-7 7c-1.93 0-3.68-.79-4.94-2.06l-1.42 1.42C8.27 19.99 10.51 21 13 21c4.97 0 9-4.03 9-9s-4.03-9-9-9zm-1 5v5l4.28 2.54.72-1.21-3.5-2.08V8H12z",
    )
  }

  /** 设置（齿轮，实心）。 */
  val Settings: ImageVector by lazy {
    filledIcon(
      "Settings",
      "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z",
    )
  }

  /** GitHub 标记（Octocat，实心；viewBox 16）。 */
  val GitHub: ImageVector by lazy {
    filledIcon(
      name = "GitHub",
      pathData =
        "M8 0C3.58 0 0 3.58 0 8c0 3.54 2.29 6.53 5.47 7.59.4.07.55-.17.55-.38 0-.19-.01-.82-.01-1.49-2.01.37-2.53-.49-2.69-.94-.09-.23-.48-.94-.82-1.13-.28-.15-.68-.52-.01-.53.63-.01 1.08.58 1.23.82.72 1.21 1.87.87 2.33.66.07-.52.28-.87.51-1.07-1.78-.2-3.64-.89-3.64-3.95 0-.87.31-1.59.82-2.15-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82.64-.18 1.32-.27 2-.27s1.36.09 2 .27c1.53-1.04 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.15 0 3.07-1.87 3.75-3.65 3.95.29.25.54.73.54 1.48 0 1.07-.01 1.93-.01 2.2 0 .21.15.46.55.38A8.01 8.01 0 0 0 16 8c0-4.42-3.58-8-8-8z",
      viewport = 16f,
    )
  }
}

private fun strokeIcon(
  name: String,
  pathData: String,
  strokeWidth: Float = 1.85f,
  fill: Boolean = false,
  fillType: PathFillType = PathFillType.EvenOdd,
): ImageVector =
  ImageVector.Builder(
    name = "GitNoteIcons.$name",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
  )
    .addPath(
      pathData = addPathNodes(pathData),
      pathFillType = fillType,
      name = name,
      fill = if (fill) SolidColor(Color.Black) else null,
      stroke = SolidColor(Color.Black),
      strokeLineWidth = strokeWidth,
      strokeLineCap = StrokeCap.Round,
      strokeLineJoin = StrokeJoin.Round,
    )
    .build()

private fun filledIcon(
  name: String,
  pathData: String,
  viewport: Float = 24f,
): ImageVector =
  ImageVector.Builder(
    name = "GitNoteIcons.$name",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = viewport,
    viewportHeight = viewport,
  )
    .addPath(
      pathData = addPathNodes(pathData),
      pathFillType = PathFillType.NonZero,
      name = name,
      fill = SolidColor(Color.Black),
    )
    .build()
