package com.gitnote.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.gitnote.app.R
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Library 列表里“最近更新 / 收藏时间”的相对时间模型。
 * 纯数据，便于用固定时钟做 JVM 单测；文案在 Composable 层用资源映射。
 */
sealed interface RelativeTime {
  data object JustNow : RelativeTime

  data class MinutesAgo(val value: Int) : RelativeTime

  data class HoursAgo(val value: Int) : RelativeTime

  data object Yesterday : RelativeTime

  data class DaysAgo(val value: Int) : RelativeTime

  /** 超过 6 天显示日期；`year == null` 表示与当前年份相同，不显示年份。 */
  data class CalendarDate(val year: Int?, val month: Int, val day: Int) : RelativeTime
}

/**
 * 计算 [timestamp] 相对 [now] 的展示粒度：
 * 刚刚 / N 分钟前 / N 小时前 / 昨天 / N 天前（2–6 天）/ 日期（≥7 天）。
 * 未来时间（时钟偏差）按“刚刚”处理；时区由 [zone] 注入。
 */
fun relativeTime(
  timestamp: Long,
  now: Long,
  zone: ZoneId = ZoneId.systemDefault(),
): RelativeTime {
  val diff = now - timestamp
  if (diff <= 0L) return RelativeTime.JustNow
  val minutes = diff / 60_000L
  if (minutes < 1L) return RelativeTime.JustNow
  if (minutes < 60L) return RelativeTime.MinutesAgo(minutes.toInt())
  val hours = minutes / 60L
  if (hours < 24L) return RelativeTime.HoursAgo(hours.toInt())

  val date = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
  val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
  val days = ChronoUnit.DAYS.between(date, today)
  return when {
    days <= 0L -> RelativeTime.HoursAgo(hours.toInt())
    days == 1L -> RelativeTime.Yesterday
    days < 7L -> RelativeTime.DaysAgo(days.toInt())
    date.year == today.year -> RelativeTime.CalendarDate(null, date.monthValue, date.dayOfMonth)
    else -> RelativeTime.CalendarDate(date.year, date.monthValue, date.dayOfMonth)
  }
}

/** 把 [relativeTime] 模型映射为 `library_time_*` 资源文案。 */
@Composable
fun relativeTimeLabel(time: RelativeTime): String =
  when (time) {
    RelativeTime.JustNow -> stringResource(R.string.library_time_just_now)
    is RelativeTime.MinutesAgo -> stringResource(R.string.library_time_minutes, time.value)
    is RelativeTime.HoursAgo -> stringResource(R.string.library_time_hours, time.value)
    RelativeTime.Yesterday -> stringResource(R.string.library_time_yesterday)
    is RelativeTime.DaysAgo -> stringResource(R.string.library_time_days, time.value)
    is RelativeTime.CalendarDate ->
      if (time.year != null) {
        stringResource(R.string.library_time_date_year, time.year, time.month, time.day)
      } else {
        stringResource(R.string.library_time_date, time.month, time.day)
      }
  }
