package com.tgfeed.service

object VideoScoring {
    fun rating(views: Long, likes: Long, favorites: Long, reports: Long): Long =
        views + likes * 3 + favorites * 5 - reports * 10

    fun progressPercent(maxPositionSec: Int?, durationSec: Int?): Int? {
        if (maxPositionSec == null || durationSec == null || durationSec <= 0) return null
        return ((maxPositionSec.toDouble() / durationSec.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    }

    fun isCompleted(positionSec: Int, durationSec: Int?): Boolean =
        durationSec != null && durationSec > 0 &&
            (positionSec >= kotlin.math.ceil(durationSec * 0.9).toInt() ||
                (durationSec > 10 && durationSec - positionSec <= 5))
}
