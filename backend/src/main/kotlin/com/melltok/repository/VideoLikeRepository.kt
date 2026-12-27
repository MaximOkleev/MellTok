package com.melltok.repository

import com.melltok.model.VideoLike
import com.melltok.model.Video
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface VideoLikeRepository : JpaRepository<VideoLike, Long> {
    @Query("""select v from Video v, VideoLike l where v.id = l.videoId and l.userId = :userId
        and l.createdAt > :since
        and v.status = com.melltok.model.VideoStatus.ACTIVE
        and v.processingStatus = com.melltok.model.VideoProcessingStatus.READY
        and not exists (select h.id from HiddenVideo h where h.videoId = v.id and h.userId = :userId)
        and not exists (select r.id from VideoReport r where r.videoId = v.id and r.userId = :userId)
        order by l.createdAt desc, l.id desc""")
    fun recentLikedVideos(@Param("userId") userId: Long, @Param("since") since: Instant, pageable: Pageable): List<Video>

    fun existsByUserIdAndVideoId(userId: Long, videoId: Long): Boolean
    fun findByUserIdAndVideoId(userId: Long, videoId: Long): VideoLike?
    fun deleteAllByUserId(userId: Long)
    fun deleteAllByVideoId(videoId: Long)
    fun findAllByUserIdAndVideoIdIn(userId: Long, videoIds: Collection<Long>): List<VideoLike>

    @Query("select v.videoId from VideoLike v where v.userId = :userId")
    fun likedVideoIds(@Param("userId") userId: Long): List<Long>

    @Query("select v.videoId as videoId, count(v) as total from VideoLike v where v.videoId in :videoIds group by v.videoId")
    fun countsByVideoIds(@Param("videoIds") videoIds: Collection<Long>): List<VideoCountProjection>
}
