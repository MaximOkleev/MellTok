package com.melltok.repository

import com.melltok.model.VideoProgress
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface VideoProgressRepository : JpaRepository<VideoProgress, Long> {
    @Query("""select p.videoId from VideoProgress p where p.userId = :userId
        and p.quickExitPenalized = true and p.completed = false and p.maxPositionSec between 1 and 4 and p.updatedAt >= :since
        order by p.updatedAt desc, p.id desc""")
    fun recentSkips(@Param("userId") userId: Long, @Param("since") since: java.time.Instant,
                    pageable: org.springframework.data.domain.Pageable): List<Long>

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from VideoProgress p where p.userId = :uid and p.videoId = :vid")
    fun lockResume(@Param("uid") uid: Long, @Param("vid") vid: Long): VideoProgress?

    fun findByUserIdAndVideoId(userId: Long, videoId: Long): VideoProgress?
    fun findAllByUserIdAndVideoIdIn(userId: Long, videoIds: Collection<Long>): List<VideoProgress>
    fun findAllByVideoIdIn(videoIds: Collection<Long>): List<VideoProgress>
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
    fun deleteByUserIdAndVideoId(userId: Long, videoId: Long)

    @Query("select coalesce(avg(p.maxPositionSec * 100.0 / nullif(p.durationSec, 0)), 0) from VideoProgress p where p.durationSec is not null")
    fun averageProgressPercent(): Double

    fun countByCompletedTrue(): Long
    fun countByQuickExitPenalizedTrue(): Long
}
