package com.tgfeed.repository

import com.tgfeed.model.Video
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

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
    fun videosByCategory(
        @Param("category") category: String,
        @Param("limit") limit: Int
    ): List<Video>

    @Query(
        value = """
        select * from videos
        where lower(coalesce(tags, '')) like lower(concat('%', :tag, '%'))
        order by created_at desc
        limit :limit
    """,
        nativeQuery = true
    )
    fun videosByTag(
        @Param("tag") tag: String,
        @Param("limit") limit: Int
    ): List<Video>
}