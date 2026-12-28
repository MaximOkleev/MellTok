package com.melltok.repository

import com.melltok.model.RecommendationDelivery
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface RecommendationDeliveryRepository : JpaRepository<RecommendationDelivery, Long> {
    fun findByUserIdAndSessionIdAndVideoId(userId: Long, sessionId: UUID, videoId: Long): RecommendationDelivery?

    fun findByUserIdAndSessionIdAndPageNumberOrderById(
        userId: Long, sessionId: UUID, pageNumber: Int
    ): List<RecommendationDelivery>

    @Modifying
    @Query("delete from RecommendationDelivery d where d.deliveredAt < :cutoff")
    fun expire(@Param("cutoff") cutoff: Instant): Int
}
