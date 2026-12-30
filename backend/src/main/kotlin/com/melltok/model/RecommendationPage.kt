package com.melltok.model

import jakarta.persistence.*
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "recommendation_pages", uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "session_id", "page_number"])])
class RecommendationPage(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long = 0,
    @Column(nullable = false) var userId: Long,
    @Column(nullable = false) var sessionId: UUID,
    @Column(nullable = false) var pageNumber: Int,
    @Column(nullable = false) var hasMore: Boolean,
    @Column(nullable = false) var deliveredAt: Instant = Instant.now()
)
