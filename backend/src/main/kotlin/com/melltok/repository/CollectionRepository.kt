package com.melltok.repository

import com.melltok.model.CollectionItem
import com.melltok.model.VideoCollection
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

private const val VISIBLE_VIDEO = """
    v.status = com.melltok.model.VideoStatus.ACTIVE
    and v.processingStatus = com.melltok.model.VideoProcessingStatus.READY
    and not exists (select h.id from HiddenVideo h where h.videoId = v.id and h.userId = :userId)
    and not exists (select r.id from VideoReport r where r.videoId = v.id and r.userId = :userId
                    and r.status = com.melltok.model.VideoReportStatus.OPEN)
"""

private const val VISIBLE_ITEMS = """
    select i from CollectionItem i join fetch i.video v
    where i.collection.id = :collectionId and """ + VISIBLE_VIDEO

interface CollectionRepository : JpaRepository<VideoCollection, Long> {
    fun findByAccountIdAndId(userId: Long, id: Long): VideoCollection?
    fun findByAccountIdAndNameKey(userId: Long, nameKey: String): VideoCollection?

    @Query("""select c.id as id, c.name as name, c.nameKey as nameKey, count(v.id) as total,
        sum(case when v.id = :videoId then 1 else 0 end) as included,
        max(case when i.resumePoint = true then v.id else null end) as resumeVideoId
        from VideoCollection c left join CollectionItem i on c.id = i.collection.id
        left join i.video v on """ + VISIBLE_VIDEO + """
        where c.account.id = :userId group by c.id, c.name, c.nameKey order by c.id desc""")
    fun summaries(@Param("userId") userId: Long, @Param("videoId") videoId: Long): List<CollectionSummary>
}

interface CollectionSummary {
    val id: Long
    val name: String
    val nameKey: String
    val total: Long
    val included: Long
    val resumeVideoId: Long?
}

interface CollectionItemRepository : JpaRepository<CollectionItem, Long> {
    fun existsByCollectionIdAndVideoId(collectionId: Long, videoId: Long): Boolean
    fun deleteByCollectionIdAndVideoId(collectionId: Long, videoId: Long)
    fun findByCollectionIdAndResumePointTrue(collectionId: Long): CollectionItem?

    @Query(VISIBLE_ITEMS + " and v.id = :videoId")
    fun visibleItem(@Param("collectionId") collectionId: Long, @Param("userId") userId: Long,
                    @Param("videoId") videoId: Long): CollectionItem?

    @Query(VISIBLE_ITEMS + " and i.resumePoint = true")
    fun visibleResume(@Param("collectionId") collectionId: Long, @Param("userId") userId: Long): CollectionItem?

    @Query(VISIBLE_ITEMS + " and i.sortPosition > :after and i.sortPosition < :before")
    fun visible(@Param("collectionId") collectionId: Long, @Param("userId") userId: Long,
                @Param("after") after: Long, @Param("before") before: Long, pageable: Pageable): List<CollectionItem>
}
