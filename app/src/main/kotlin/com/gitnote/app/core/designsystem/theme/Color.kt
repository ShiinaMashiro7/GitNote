package com.gitnote.app.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * GitNote V2 的浅色视觉令牌。
 * 设计稿位于 design/v2/prototype/style.css；深色方案确定后再补充对应令牌。
 *
 * 前 8 个令牌沿用既有命名，OnboardingScreen 等已有页面直接依赖它们。
 */
val GitNoteInk = Color(0xFF191A20)
val GitNoteMuted = Color(0xFF747681)
val GitNoteLine = Color(0xFFECEDF0)
val GitNoteSoft = Color(0xFFF5F5F7)
val GitNoteRed = Color(0xFFF43250)
val GitNoteRose = Color(0xFFFFF0F2)
val GitNoteIndigo = Color(0xFF6045DE)
val GitNoteSurface = Color(0xFFFFFFFF)

// ---- 扩展文字与前景色 ----
/** 主按钮文字、深色封面上的文字。 */
val GitNoteOnRed = Color(0xFFFFFFFF)

/** 正文段落（V2 story p 的 #43454e）。 */
val GitNoteBody = Color(0xFF43454E)

/** 卡片描述（V2 .copy span 的 #353640）。 */
val GitNoteSubtle = Color(0xFF353640)

/** 卡片 meta 行（Star 数、语言名）。 */
val GitNoteMeta = Color(0xFF656670)

/** 卡片作者 @handle（V2 .who 的 #676875）。 */
val GitNoteAuthor = Color(0xFF676875)

/** 底部导航未选中图标（V2 .foot 的 #51525d）。 */
val GitNoteIconMuted = Color(0xFF51525D)

/** 空态/错误态图标与浅色提示图标（V2 .empty svg 的 #9b9dab）。 */
val GitNoteIconFaint = Color(0xFF9B9DAB)

/** 输入提示、占位符（V2 .searchbox 的 #858791）。 */
val GitNotePlaceholder = Color(0xFF858791)

/** 未选中 tab 文字（V2 .tabs 的 #646671 / chips 的 #60616c）。 */
val GitNoteTabUnselected = Color(0xFF646671)

/** 浅色分割带（V2 .divider 的 #f6f6f8）。 */
val GitNoteDividerSoft = Color(0xFFF6F6F8)

// ---- 强调色与语义色 ----
/** AI 入口、AI 胶囊的浅紫底（V2 .ai 的 #eeeaff）。 */
val GitNoteIndigoSoft = Color(0xFFEEE9FF)

/** 浅紫底上的深紫文字（V2 .brief .lead 的 #473597）。 */
val GitNoteIndigoDeep = Color(0xFF473597)

/** 已 Star 状态（V2 .actions .starred 的 #af6408）。 */
val GitNoteGold = Color(0xFFAF6408)

/** 增长量/提醒数字（V2 .growth 的 #e92d49）。 */
val GitNoteStarAccent = Color(0xFFE92D49)

/** 离线提示条底色（V2 .off 的 #fff6e3）。 */
val GitNoteWarnBackground = Color(0xFFFFF6E3)

/** 离线提示条文字（V2 .off 的 #82531c）。 */
val GitNoteWarnText = Color(0xFF82531C)

/** 过期内容提示条底色。 */
val GitNoteStaleBackground = Color(0xFFF4F2FF)

/** 过期内容提示条文字。 */
val GitNoteStaleText = Color(0xFF4A3DC4)

/** 错误/危险态文字（删除、清除个人数据等）。 */
val GitNoteDanger = GitNoteRed

// ---- 遮罩、代码与封面 ----
/** 弹层遮罩（V2 .mask 的 #0a0b184d）。 */
val GitNoteScrim = Color(0x800A0B18)

/** 封面上的 AI 速览胶囊底色（V2 .quick 的 #17192ba8）。 */
val GitNoteTranslucentChip = Color(0xA817192B)

/** AI 速览胶囊的细描边（V2 .quick 的 #ffffff4a）。 */
val GitNoteTranslucentChipBorder = Color(0x4DFFFFFF)

/** 代码块浅灰底。 */
val GitNoteCodeBackground = Color(0xFFF5F5F7)

/** 代码块描边。 */
val GitNoteCodeBorder = Color(0xFFE9EAEF)

/** 代码块正文。 */
val GitNoteCodeText = Color(0xFF24262F)

/** 行内代码浅灰底。 */
val GitNoteInlineCodeBackground = Color(0xFFEFF0F4)

/** 行内代码文字。 */
val GitNoteInlineCodeText = Color(0xFF2B2D38)

/** 双列发现流的页面底色（V2 .feed 的 #f5f5f7）。 */
val GitNoteFeedBackground = Color(0xFFF5F5F7)

/** 次要文字/图标在按下态或禁用态的透明度约定。 */
const val GitNoteDisabledAlpha: Float = 0.38f
