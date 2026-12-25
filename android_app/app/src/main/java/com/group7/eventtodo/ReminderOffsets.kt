package com.group7.eventtodo

import java.time.ZonedDateTime

internal object ReminderOffsets {
    data class Preset(val label: String, val amount: Long, val unit: String)
    val presets = listOf(
        Preset("活動開始時", 0, "分鐘"), Preset("提前 10 分鐘", 10, "分鐘"),
        Preset("提前 15 分鐘", 15, "分鐘"), Preset("提前 30 分鐘", 30, "分鐘"),
        Preset("提前 1 小時", 1, "小時"), Preset("提前 2 小時", 2, "小時"),
        Preset("提前 1 天", 1, "天"), Preset("提前 2 天", 2, "天"), Preset("提前 1 週", 7, "天")
    )
    fun at(anchor: ZonedDateTime, amount: Long, unit: String): Long {
        val limit = when (unit) { "分鐘" -> 525600L; "小時" -> 8760L; "天" -> 365L; else -> error("請選擇分鐘、小時或天") }
        require(amount in 0..limit) { "提前時間最多可設定 365 天" }
        return when (unit) {
            "分鐘" -> anchor.minusMinutes(amount)
            "小時" -> anchor.minusHours(amount)
            else -> anchor.minusDays(amount)
        }.toInstant().toEpochMilli()
    }
}
