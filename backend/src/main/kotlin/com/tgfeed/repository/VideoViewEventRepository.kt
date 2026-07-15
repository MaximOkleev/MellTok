package com.tgfeed.repository

import com.tgfeed.model.VideoViewEvent
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface DailyCountProjection {
    val bucket: String
    val total: Long
}

interface VideoViewEventRepository : JpaRepository<VideoViewEvent, Long> {
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)

    @Query(
        value = """
            select cast(watched_at as date)::text as bucket, count(*) as total
            from video_view_events
            where watched_at >= :since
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
            where watched_at >= :since
            group by cast(watched_at as date)
            order by cast(watched_at as date)
        """,
        nativeQuery = true
    )
    fun activeUsersByDay(@Param("since") since: Instant): List<DailyCountProjection>

    @Query("select count(distinct v.userId) from VideoViewEvent v where v.watchedAt >= :since")
    fun activeUsersSince(@Param("since") since: Instant): Long
}
