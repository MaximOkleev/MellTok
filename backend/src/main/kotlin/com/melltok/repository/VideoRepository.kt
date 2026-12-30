package com.melltok.repository

import com.melltok.model.Video
import com.melltok.model.VideoStatus
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.JpaSpecificationExecutor
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import jakarta.persistence.LockModeType
import java.time.Instant

interface StatCountProjection {
    val name: String
    val total: Long
}

interface VideoCountProjection {
    val videoId: Long
    val total: Long
}

interface CategoryStatsProjection {
    val name: String
    val videos: Long
    val views: Long
    val likes: Long
}

interface VisualCandidate {
    val id: Long
    val visualSignature: String
}

interface VideoStorageProjection {
    val id: Long
    val storedFileName: String
    val previewFileName: String?
    val thumbnailSheetFileName: String?
}

// Shared by the diagnostics counter and the locked catalog selection.
internal const val RETRYABLE_AI_FAILURE = """status <> 'DELETED' and ai_status = 'FAILED'
    and upper(ai_error) in ('MODEL_UNAVAILABLE','MODEL_OFFLINE','MODEL_MISSING',
                            'MODEL_ERROR','INVALID_RESPONSE','CLIP_UNAVAILABLE')"""

internal const val UNPROCESSED_AI = """status <> 'DELETED' and processing_status = 'READY'
    and ai_status = 'PENDING' and not exists (
        select 1 from video_ai_job_items i join video_ai_jobs j on j.id = i.job_id
        where i.video_id = videos.id and j.status in ('QUEUED','PROCESSING'))"""

interface VideoRepository : JpaRepository<Video, Long>, JpaSpecificationExecutor<Video> {
    @Query(value = "select id from videos where $RETRYABLE_AI_FAILURE order by id for update", nativeQuery = true)
    fun lockAiFailureIds(): List<Long>

    @Query(value = "select id from videos where $UNPROCESSED_AI order by id for update", nativeQuery = true)
    fun lockUnprocessedIds(): List<Long>

    @Query("select v.id as id, v.visualSignature as visualSignature from Video v where v.visualSignature is not null and v.status <> com.melltok.model.VideoStatus.DELETED and abs(v.durationSec - :seconds) <= 2 order by v.id")
    fun visualCandidates(@Param("seconds") seconds: Int): List<VisualCandidate>

    fun findByTelegramMessageId(telegramMessageId: Long): Video?
    fun existsByTelegramMessageId(telegramMessageId: Long): Boolean
    fun findByFileHash(fileHash: String): Video?

    @Query("""select count(v) from Video v where v.storedFileName in :names
        or v.previewFileName in :names or v.thumbnailSheetFileName in :names""")
    fun countMediaReferences(@Param("names") names: Collection<String>): Long

    @Query("""select count(v) from Video v where v.id <> :id and
        (v.storedFileName = :name or v.previewFileName = :name or v.thumbnailSheetFileName = :name)""")
    fun countOtherMediaReferences(@Param("id") id: Long, @Param("name") name: String): Long
    fun findAllByStatus(status: VideoStatus, pageable: Pageable): Page<Video>
    fun countByStatus(status: VideoStatus): Long

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Video v where v.id in :ids order by v.id")
    fun lockAllByIdIn(@Param("ids") ids: Collection<Long>): List<Video>

    @Query(value = """
        select v.* from videos v
        left join (select video_id, count(*) as n from video_likes group by video_id) l on l.video_id = v.id
        left join (select video_id, count(*) as n from video_favorites group by video_id) f on f.video_id = v.id
        left join (select video_id, count(*) as n from video_reports where status = 'OPEN' group by video_id) r on r.video_id = v.id
        where v.status = 'ACTIVE' and v.processing_status = 'READY'
          and not exists (select 1 from hidden_videos h where h.user_id = :userId and h.video_id = v.id)
          and not exists (select 1 from video_reports x where x.user_id = :userId and x.video_id = v.id and x.status = 'OPEN')
        order by (v.views + coalesce(l.n, 0) * 3 + coalesce(f.n, 0) * 5 - coalesce(r.n, 0) * 10) desc,
                 v.created_at desc, v.id desc
        limit :limit
    """, nativeQuery = true)
    fun popularVideos(@Param("userId") userId: Long, @Param("limit") limit: Int): List<Video>

    @Query(value = "select * from videos where status <> 'DELETED' order by views desc, created_at desc, id desc limit :limit", nativeQuery = true)
    fun topByViews(@Param("limit") limit: Int): List<Video>

    @Query(value = "select * from videos where status <> 'DELETED' order by likes desc, created_at desc, id desc limit :limit", nativeQuery = true)
    fun topByLikes(@Param("limit") limit: Int): List<Video>

    @Query(value = """
        select v.* from videos v
        left join (select video_id, count(*) as n from video_likes group by video_id) l on l.video_id = v.id
        left join (select video_id, count(*) as n from video_favorites group by video_id) f on f.video_id = v.id
        left join (select video_id, count(*) as n from video_reports where status = 'OPEN' group by video_id) r on r.video_id = v.id
        where v.status <> 'DELETED'
        order by (v.views + coalesce(l.n, 0) * 3 + coalesce(f.n, 0) * 5 - coalesce(r.n, 0) * 10) desc,
                 v.created_at desc, v.id desc
        limit :limit
    """, nativeQuery = true)
    fun topByRating(@Param("limit") limit: Int): List<Video>

    @Query(value = """
        select v.* from videos v
        left join (select video_id, count(*) as n from video_favorites group by video_id) f on f.video_id = v.id
        where v.status <> 'DELETED'
        order by coalesce(f.n, 0) desc, v.created_at desc, v.id desc limit :limit
    """, nativeQuery = true)
    fun topByFavorites(@Param("limit") limit: Int): List<Video>

    @Query(value = """
        select v.* from videos v
        join (select video_id, count(*) as n from video_reports where status = 'OPEN' group by video_id) r on r.video_id = v.id
        where v.status <> 'DELETED'
        order by r.n desc, v.created_at desc, v.id desc limit :limit
    """, nativeQuery = true)
    fun controversialVideos(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select coalesce(nullif(trim(category), ''), 'Без категории') as name, count(*) as total
        from videos where status <> 'DELETED'
        group by coalesce(nullif(trim(category), ''), 'Без категории')
        order by count(*) desc, name limit :limit
        """,
        nativeQuery = true
    )
    fun topCategories(@Param("limit") limit: Int): List<StatCountProjection>

    @Query(
        value = """
        select trim(tag) as name, count(*) as total
        from videos, unnest(string_to_array(coalesce(tags, ''), ',')) as tag
        where trim(tag) <> '' and status <> 'DELETED'
        group by trim(tag) order by count(*) desc, name limit :limit
        """,
        nativeQuery = true
    )
    fun topTags(@Param("limit") limit: Int): List<StatCountProjection>

    @Query(
        value = """
        select coalesce(nullif(trim(category), ''), 'Без категории') as name,
               count(*) as videos, coalesce(sum(views), 0) as views, coalesce(sum(likes), 0) as likes
        from videos where status <> 'DELETED'
        group by coalesce(nullif(trim(category), ''), 'Без категории')
        order by count(*) desc
        """,
        nativeQuery = true
    )
    fun categoryStats(): List<CategoryStatsProjection>

    fun countByCreatedAtAfter(value: Instant): Long

    @Query(value = "select coalesce(avg(duration_sec), 0) from videos where duration_sec is not null and status <> 'DELETED'", nativeQuery = true)
    fun averageDurationSec(): Double

    @Query(value = "select coalesce(avg(likes), 0) from videos where status <> 'DELETED'", nativeQuery = true)
    fun averageLikesPerVideo(): Double

    @Query(value = "select coalesce(sum(views), 0) from videos where status <> 'DELETED'", nativeQuery = true)
    fun totalViews(): Long

    @Query(value = "select coalesce(sum(likes), 0) from videos where status <> 'DELETED'", nativeQuery = true)
    fun totalLikes(): Long

    @Query(value = "select count(*) from videos where status <> 'DELETED' and preview_file_name is null", nativeQuery = true)
    fun countWithoutPreview(): Long

    @Query(value = "select count(*) from videos where status <> 'DELETED' and duration_sec is null", nativeQuery = true)
    fun countWithoutDuration(): Long

    @Query(value = "select count(*) from videos where status <> 'DELETED' and (category is null or trim(category) = '')", nativeQuery = true)
    fun countWithoutCategory(): Long

    @Query(value = "select count(*) from videos where status <> 'DELETED' and (tags is null or trim(tags) = '')", nativeQuery = true)
    fun countWithoutTags(): Long

    @Query("select v.id as id, v.storedFileName as storedFileName, v.previewFileName as previewFileName, v.thumbnailSheetFileName as thumbnailSheetFileName from Video v where v.status <> com.melltok.model.VideoStatus.DELETED")
    fun storageRecords(): List<VideoStorageProjection>
}
