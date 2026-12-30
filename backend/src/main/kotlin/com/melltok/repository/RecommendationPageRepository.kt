package com.melltok.repository

import com.melltok.model.RecommendationPage
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface RecommendationPageRepository : JpaRepository<RecommendationPage, Long> {
    fun findByUserIdAndSessionIdAndPageNumber(userId: Long, sessionId: UUID, pageNumber: Int): RecommendationPage?
    fun deleteAllByUserId(userId: Long)
    @Modifying
    @Query("delete from RecommendationPage p where p.deliveredAt < :cutoff")
    fun expire(@Param("cutoff") cutoff: Instant): Int
}
