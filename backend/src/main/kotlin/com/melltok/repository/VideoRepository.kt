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

interface VideoStorageProjection {
    val id: Long
    val storedFileName: String
    val previewFileName: String?
    val thumbnailSheetFileName: String?
}

interface VideoRepository : JpaRepository<Video, Long>, JpaSpecificationExecutor<Video> {
    fun findByTelegramMessageId(telegramMessageId: Long): Video?
    fun existsByTelegramMessageId(telegramMessageId: Long): Boolean
    fun findByFileHash(fileHash: String): Video?

    @Query("""select count(v) from Video v where v.storedFileName in :names
        or v.previewFileName in :names or v.thumbnailSheetFileName in :names""")
    fun countMediaReferences(@Param("names") names: Collection<String>): Long
    fun findAllByStatus(status: VideoStatus, pageable: Pageable): Page<Video>
    fun countByStatus(status: VideoStatus): Long

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Video v where v.id in :ids order by v.id")
    fun lockAllByIdIn(@Param("ids") ids: Collection<Long>): List<Video>

    @Query(value = "select * from videos where status = 'ACTIVE' and processing_status = 'READY' order by random() limit :limit", nativeQuery = true)
    fun randomVideos(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
            select * from videos
            where status = 'ACTIVE' and processing_status = 'READY'
              and (lower(coalesce(caption, '')) like lower(concat('%', :q, '%'))
               or lower(coalesce(category, '')) like lower(concat('%', :q, '%'))
               or lower(coalesce(tags, '')) like lower(concat('%', :q, '%')))
            order by created_at desc
            limit :limit
        """,
        nativeQuery = true
    )
    fun searchVideos(@Param("q") q: String, @Param("limit") limit: Int): List<Video>

    @Query(value = "select * from videos where status = 'ACTIVE' and processing_status = 'READY' order by created_at desc limit :limit", nativeQuery = true)
    fun latestVideos(@Param("limit") limit: Int): List<Video>

    @Query(value = "select * from videos where status = 'ACTIVE' and processing_status = 'READY' and id < :afterId order by id desc limit :limit", nativeQuery = true)
    fun latestVideosAfter(@Param("afterId") afterId: Long, @Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select * from videos
        where status = 'ACTIVE' and processing_status = 'READY'
          and lower(coalesce(category, '')) = lower(:category)
        order by created_at desc
        limit :limit
        """,
        nativeQuery = true
    )
    fun videosByCategory(@Param("category") category: String, @Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select * from videos
        where status = 'ACTIVE' and processing_status = 'READY'
          and lower(coalesce(tags, '')) like lower(concat('%', :tag, '%'))
        order by created_at desc
        limit :limit
        """,
        nativeQuery = true
    )
    fun videosByTag(@Param("tag") tag: String, @Param("limit") limit: Int): List<Video>

    @Query(value = "select * from videos where id in (:ids) and status <> 'DELETED' order by created_at desc limit :limit", nativeQuery = true)
    fun videosByIds(@Param("ids") ids: Collection<Long>, @Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select v.* from videos v
        where v.status = 'ACTIVE' and v.processing_status = 'READY'
        order by (
            v.views
            + (select count(*) from video_likes l where l.video_id = v.id) * 3
            + (select count(*) from video_favorites f where f.video_id = v.id) * 5
            - (select count(*) from video_reports r where r.video_id = v.id and r.status = 'OPEN') * 10
        ) desc, v.created_at desc
        limit :limit
        """,
        nativeQuery = true
    )
    fun popularVideos(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select v.* from videos v
        where v.status = 'ACTIVE' and v.processing_status = 'READY'
          and lower(coalesce(v.category, '')) in (:categories)
        order by (
            v.views
            + (select count(*) from video_likes l where l.video_id = v.id) * 3
            + (select count(*) from video_favorites f where f.video_id = v.id) * 5
            - (select count(*) from video_reports r where r.video_id = v.id and r.status = 'OPEN') * 10
        ) desc, v.created_at desc
        limit :limit
        """,
        nativeQuery = true
    )
    fun popularVideosByCategories(
        @Param("categories") categories: Collection<String>,
        @Param("limit") limit: Int
    ): List<Video>

    @Query(value = "select * from videos where status <> 'DELETED' order by views desc, created_at desc limit :limit", nativeQuery = true)
    fun topByViews(@Param("limit") limit: Int): List<Video>

    @Query(value = "select * from videos where status <> 'DELETED' order by likes desc, created_at desc limit :limit", nativeQuery = true)
    fun topByLikes(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select v.* from videos v where v.status <> 'DELETED'
        order by (
            v.views
            + (select count(*) from video_likes l where l.video_id = v.id) * 3
            + (select count(*) from video_favorites f where f.video_id = v.id) * 5
            - (select count(*) from video_reports r where r.video_id = v.id and r.status = 'OPEN') * 10
        ) desc, v.created_at desc limit :limit
        """,
        nativeQuery = true
    )
    fun topByRating(@Param("limit") limit: Int): List<Video>

    @Query(value = "select v.* from videos v where v.status <> 'DELETED' order by (select count(*) from video_favorites f where f.video_id = v.id) desc, v.created_at desc limit :limit", nativeQuery = true)
    fun topByFavorites(@Param("limit") limit: Int): List<Video>

    @Query(value = "select v.* from videos v where v.status <> 'DELETED' and (select count(*) from video_reports r where r.video_id = v.id and r.status = 'OPEN') > 0 order by (select count(*) from video_reports r where r.video_id = v.id and r.status = 'OPEN') desc, v.created_at desc limit :limit", nativeQuery = true)
    fun controversialVideos(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select coalesce(nullif(trim(category), ''), 'Без категории') as name, count(*) as total
        from videos where status <> 'DELETED'
        group by coalesce(nullif(trim(category), ''), 'Без категории')
        order by count(*) desc limit :limit
        """,
        nativeQuery = true
    )
    fun topCategories(@Param("limit") limit: Int): List<StatCountProjection>

    @Query(
        value = """
        select trim(tag) as name, count(*) as total
        from videos, regexp_split_to_table(coalesce(tags, ''), ',') as tag
        where trim(tag) <> '' and status <> 'DELETED'
        group by trim(tag) order by count(*) desc limit :limit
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
