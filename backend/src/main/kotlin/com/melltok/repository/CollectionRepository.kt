package com.melltok.repository

import com.melltok.model.CollectionItem
import com.melltok.model.VideoCollection
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface CollectionRepository : JpaRepository<VideoCollection, Long> {
    fun findByUserIdAndId(userId: Long, id: Long): VideoCollection?
    fun findByUserIdAndNameKey(userId: Long, nameKey: String): VideoCollection?

    @Query("""select c.id as id, c.name as name, count(i.id) as total,
        sum(case when i.videoId = :videoId then 1 else 0 end) as included
        from VideoCollection c left join CollectionItem i on c.id = i.collectionId
        where c.userId = :userId group by c.id, c.name order by c.id desc""")
    fun summaries(@Param("userId") userId: Long, @Param("videoId") videoId: Long): List<CollectionSummary>
}

interface CollectionSummary {
    val id: Long
    val name: String
    val total: Long
    val included: Long
}

interface CollectionItemRepository : JpaRepository<CollectionItem, Long> {
    fun existsByCollectionIdAndVideoId(collectionId: Long, videoId: Long): Boolean
    fun deleteByCollectionIdAndVideoId(collectionId: Long, videoId: Long)
    fun deleteAllByCollectionId(collectionId: Long)

    @Query("""select i from CollectionItem i join Video v on i.videoId = v.id
        where i.collectionId = :collectionId and i.id < :before
          and v.status = com.melltok.model.VideoStatus.ACTIVE
          and v.processingStatus = com.melltok.model.VideoProcessingStatus.READY
          and not exists (select h.id from HiddenVideo h where h.videoId = v.id and h.userId = :userId)
          and not exists (select r.id from VideoReport r where r.videoId = v.id and r.userId = :userId
                          and r.status = com.melltok.model.VideoReportStatus.OPEN)
        order by i.id desc""")
    fun visible(@Param("collectionId") collectionId: Long, @Param("userId") userId: Long,
                @Param("before") before: Long, pageable: Pageable): List<CollectionItem>
}
