package com.melltok.service

object VideoScoring {
    fun rating(views: Long, likes: Long, favorites: Long, reports: Long): Long =
        views + likes * 3 + favorites * 5 - reports * 10

    fun progressPercent(maxPositionSec: Int?, durationSec: Int?): Int? {
        if (maxPositionSec == null || durationSec == null || durationSec <= 0) return null
        return ((maxPositionSec.toDouble() / durationSec.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    }

    fun watchedPercent(watchedSec: Double?, durationSec: Int?): Int? {
        if (watchedSec == null || durationSec == null || durationSec <= 0) return null
        return ((watchedSec / durationSec.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    }

    fun minimumWatchSec(durationSec: Int?): Int = when {
        durationSec == null -> 5
        durationSec <= 15 -> durationSec.coerceIn(1, 3)
        durationSec <= 60 -> 5
        else -> 8
    }

    fun hasMinimumWatch(watchedSec: Double, durationSec: Int?): Boolean =
        watchedSec >= minimumWatchSec(durationSec)

    fun isCompleted(positionSec: Int, durationSec: Int?): Boolean =
        durationSec != null && durationSec > 0 &&
            (positionSec >= kotlin.math.ceil(durationSec * 0.9).toInt() ||
                (durationSec > 10 && durationSec - positionSec <= 5))

    fun isCompletedPlayback(positionSec: Int, watchedSec: Double?, durationSec: Int?): Boolean {
        if (!isCompleted(positionSec, durationSec)) return false
        if (watchedSec == null || durationSec == null) return true
        return watchedSec >= durationSec * 0.9 || (durationSec > 10 && durationSec - watchedSec <= 5.0)
    }
}
