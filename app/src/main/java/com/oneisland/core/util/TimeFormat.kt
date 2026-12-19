package com.oneisland.core.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small Android-free time formatting helpers shared by the app and notification publisher. */
object TimeFormat {
    fun relative(nowMillis: Long, thenMillis: Long): String {
        if (thenMillis <= 0L) return "未知时间"
        val diff = nowMillis - thenMillis
        return when {
            diff < 60_000L -> "刚刚"
            diff < 3_600_000L -> "${diff / 60_000L} 分钟前"
            diff < 86_400_000L -> "${diff / 3_600_000L} 小时前"
            diff < 7 * 86_400_000L -> "${diff / 86_400_000L} 天前"
            else -> SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(thenMillis))
        }
    }

    fun clock(millis: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))

    fun dateTime(millis: Long): String =
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(millis))

    fun orderTime(millis: Long): String =
        SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(millis))
}
