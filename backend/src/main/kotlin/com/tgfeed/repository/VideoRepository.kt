package com.tgfeed.repository

import com.tgfeed.model.Video
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface StatCountProjection {
    val name: String
    val total: Long
}

interface VideoRepository : JpaRepository<Video, Long> {
    fun findByTelegramMessageId(telegramMessageId: Long): Video?
    fun existsByTelegramMessageId(telegramMessageId: Long): Boolean

    @Query(value = "select * from videos order by random() limit :limit", nativeQuery = true)
    fun randomVideos(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
            select * from videos
            where lower(coalesce(caption, '')) like lower(concat('%', :q, '%'))
               or lower(coalesce(category, '')) like lower(concat('%', :q, '%'))
               or lower(coalesce(tags, '')) like lower(concat('%', :q, '%'))
            order by created_at desc
            limit :limit
        """,
        nativeQuery = true
    )
    fun searchVideos(@Param("q") q: String, @Param("limit") limit: Int): List<Video>

    @Query(value = "select * from videos order by created_at desc limit :limit", nativeQuery = true)
    fun latestVideos(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select * from videos
        where lower(coalesce(category, '')) = lower(:category)
        order by created_at desc
        limit :limit
    """,
        nativeQuery = true
    )
    fun videosByCategory(@Param("category") category: String, @Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select * from videos
        where lower(coalesce(tags, '')) like lower(concat('%', :tag, '%'))
        order by created_at desc
        limit :limit
    """,
        nativeQuery = true
    )
    fun videosByTag(@Param("tag") tag: String, @Param("limit") limit: Int): List<Video>

    @Query(value = "select * from videos where id in (:ids) order by created_at desc limit :limit", nativeQuery = true)
    fun videosByIds(@Param("ids") ids: List<Long>, @Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select v.* from videos v
        left join video_likes l on l.video_id = v.id
        left join video_favorites f on f.video_id = v.id
        left join video_reports r on r.video_id = v.id and r.status = 'OPEN'
        group by v.id
        order by (v.views + count(l.id) * 3 + count(f.id) * 5 - count(r.id) * 10) desc, v.created_at desc
        limit :limit
    """,
        nativeQuery = true
    )
    fun popularVideos(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select v.* from videos v
        left join video_likes l on l.video_id = v.id
        left join video_favorites f on f.video_id = v.id
        left join video_reports r on r.video_id = v.id and r.status = 'OPEN'
        where lower(coalesce(v.category, '')) in (:categories)
        group by v.id
        order by (v.views + count(l.id) * 3 + count(f.id) * 5 - count(r.id) * 10) desc, v.created_at desc
        limit :limit
    """,
        nativeQuery = true
    )
    fun popularVideosByCategories(
        @Param("categories") categories: List<String>,
        @Param("limit") limit: Int
    ): List<Video>

    @Query(
        value = """
        select v.* from videos v
        left join video_likes l on l.video_id = v.id
        left join video_favorites f on f.video_id = v.id
        left join video_reports r on r.video_id = v.id and r.status = 'OPEN'
        group by v.id
        order by (v.views + count(l.id) * 3 + count(f.id) * 5 - count(r.id) * 10) desc, v.created_at desc
        limit :limit
    """,
        nativeQuery = true
    )
    fun topByRating(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select v.* from videos v
        left join video_favorites f on f.video_id = v.id
        group by v.id
        order by count(f.id) desc, v.created_at desc
        limit :limit
    """,
        nativeQuery = true
    )
    fun topByFavorites(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select v.* from videos v
        left join video_reports r on r.video_id = v.id and r.status = 'OPEN'
        group by v.id
        having count(r.id) > 0
        order by count(r.id) desc, v.created_at desc
        limit :limit
    """,
        nativeQuery = true
    )
    fun controversialVideos(@Param("limit") limit: Int): List<Video>

    @Query(
        value = """
        select coalesce(nullif(trim(category), ''), 'Без категории') as name,
               count(*) as total
        from videos
        group by coalesce(nullif(trim(category), ''), 'Без категории')
        order by count(*) desc
        limit :limit
    """,
        nativeQuery = true
    )
    fun topCategories(@Param("limit") limit: Int): List<StatCountProjection>

    @Query(
        value = """
        select trim(tag) as name,
               count(*) as total
        from videos,
             regexp_split_to_table(coalesce(tags, ''), ',') as tag
        where trim(tag) <> ''
        group by trim(tag)
        order by count(*) desc
        limit :limit
    """,
        nativeQuery = true
    )
    fun topTags(@Param("limit") limit: Int): List<StatCountProjection>

    fun countByCreatedAtAfter(value: Instant): Long

    @Query(value = "select coalesce(avg(duration_sec), 0) from videos where duration_sec is not null", nativeQuery = true)
    fun averageDurationSec(): Double

    @Query(value = "select coalesce(avg(likes), 0) from videos", nativeQuery = true)
    fun averageLikesPerVideo(): Double

    @Query(value = "select * from videos order by views desc, created_at desc limit :limit", nativeQuery = true)
    fun topByViews(@Param("limit") limit: Int): List<Video>

    @Query(value = "select * from videos order by likes desc, created_at desc limit :limit", nativeQuery = true)
    fun topByLikes(@Param("limit") limit: Int): List<Video>
}
