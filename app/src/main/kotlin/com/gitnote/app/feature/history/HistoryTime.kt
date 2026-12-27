package com.gitnote.app.feature.history

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.gitnote.app.R
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 最近看过的相对时间模型（纯数据，便于用固定时钟做 JVM 单测）。
 */
sealed interface HistoryRelativeTime {
  data object JustNow : HistoryRelativeTime

  data class MinutesAgo(val value: Int) : HistoryRelativeTime

  data class HoursAgo(val value: Int) : HistoryRelativeTime

  data object Yesterday : HistoryRelativeTime

  data class DaysAgo(val value: Int) : HistoryRelativeTime

  /** 超过 6 天显示日期；`year == null` 表示与当前年份相同，不显示年份。 */
  data class CalendarDate(val year: Int?, val month: Int, val day: Int) : HistoryRelativeTime
}

/**
 * 计算 [timestamp] 相对 [now] 的展示粒度：
 * 刚刚 / N 分钟前 / N 小时前 / 昨天 / N 天前（2–6 天）/ 日期（≥7 天）。
 * 未来时间（时钟偏差）按“刚刚”处理；时区由 [zone] 注入。
 */
fun relativeTimeForHistory(
  timestamp: Long,
  now: Long,
  zone: ZoneId = ZoneId.systemDefault(),
): HistoryRelativeTime {
  val diff = now - timestamp
  if (diff <= 0L) return HistoryRelativeTime.JustNow
  val minutes = diff / 60_000L
  if (minutes < 1L) return HistoryRelativeTime.JustNow
  if (minutes < 60L) return HistoryRelativeTime.MinutesAgo(minutes.toInt())
  val hours = minutes / 60L
  if (hours < 24L) return HistoryRelativeTime.HoursAgo(hours.toInt())

  val date = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
  val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
  val days = ChronoUnit.DAYS.between(date, today)
  return when {
    days <= 0L -> HistoryRelativeTime.HoursAgo(hours.toInt())
    days == 1L -> HistoryRelativeTime.Yesterday
    days < 7L -> HistoryRelativeTime.DaysAgo(days.toInt())
    date.year == today.year ->
      HistoryRelativeTime.CalendarDate(null, date.monthValue, date.dayOfMonth)
    else ->
      HistoryRelativeTime.CalendarDate(date.year, date.monthValue, date.dayOfMonth)
  }
}

/** 把 [relativeTimeForHistory] 模型映射为 `history_time_*` 资源文案。 */
@Composable
fun historyRelativeTimeLabel(time: HistoryRelativeTime): String =
  when (time) {
    HistoryRelativeTime.JustNow -> stringResource(R.string.history_time_just_now)
    is HistoryRelativeTime.MinutesAgo ->
      stringResource(R.string.history_time_minutes, time.value)
    is HistoryRelativeTime.HoursAgo -> stringResource(R.string.history_time_hours, time.value)
    HistoryRelativeTime.Yesterday -> stringResource(R.string.history_time_yesterday)
    is HistoryRelativeTime.DaysAgo -> stringResource(R.string.history_time_days, time.value)
    is HistoryRelativeTime.CalendarDate ->
      if (time.year != null) {
        stringResource(R.string.history_time_date_year, time.year, time.month, time.day)
      } else {
        stringResource(R.string.history_time_date, time.month, time.day)
      }
  }
