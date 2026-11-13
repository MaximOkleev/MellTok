package com.melltok.repository

import com.melltok.model.VideoViewEvent
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface DailyCountProjection {
    val bucket: String
    val total: Long
}

interface VideoViewEventCountProjection {
    val videoId: Long
    val total: Long
}

interface VideoViewEventRepository : JpaRepository<VideoViewEvent, Long> {
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
    fun deleteAllByUserIdAndVideoId(userId: Long, videoId: Long)
    fun countBySuspiciousFalse(): Long

    @Query(
        value = """
            select cast(watched_at as date)::text as bucket, count(*) as total
            from video_view_events
            where watched_at >= :since and suspicious = false
            group by cast(watched_at as date)
            order by cast(watched_at as date)
        """,
        nativeQuery = true
    )
    fun viewsByDay(@Param("since") since: Instant): List<DailyCountProjection>

    @Query(
        value = """
            select cast(watched_at as date)::text as bucket, count(distinct user_id) as total
            from video_view_events
            where watched_at >= :since and suspicious = false
            group by cast(watched_at as date)
            order by cast(watched_at as date)
        """,
        nativeQuery = true
    )
    fun activeUsersByDay(@Param("since") since: Instant): List<DailyCountProjection>

    @Query("select count(distinct v.userId) from VideoViewEvent v where v.watchedAt >= :since and v.suspicious = false")
    fun activeUsersSince(@Param("since") since: Instant): Long

    @Query("select v.videoId as videoId, count(v) as total from VideoViewEvent v where v.videoId in :videoIds and v.suspicious = false group by v.videoId")
    fun countsByVideoIds(@Param("videoIds") videoIds: Collection<Long>): List<VideoViewEventCountProjection>
}
