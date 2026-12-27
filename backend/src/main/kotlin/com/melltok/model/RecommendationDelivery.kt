package com.melltok.model

import jakarta.persistence.*
import java.time.Instant
import java.util.UUID

// Persist only the source of the decision, without copying private topics or reaction history.
enum class RecommendationReason(val label: String) {
    SELECTED("Вы выбрали эту тему"),
    LEARNED("По вашим просмотрам и реакциям"),
    SIMILAR("Похоже на видео, которые вам понравились"),
    RECENT("Недавно добавлено"),
    POPULAR("В числе популярных видео"),
    DISCOVERY("Для разнообразия"),
    FALLBACK("Из непросмотренных видео")
}

@Entity
@Table(name = "recommendation_deliveries",
    uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "session_id", "video_id"])])
class RecommendationDelivery(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,
    @Column(name = "user_id", nullable = false)
    var userId: Long,
    @Column(name = "session_id", nullable = false)
    var sessionId: UUID,
    @Column(name = "video_id", nullable = false)
    var videoId: Long,
    @Column(name = "page_number", nullable = false)
    var pageNumber: Int,
    @Column(name = "has_more", nullable = false)
    var hasMore: Boolean,
    @Column(name = "delivered_at", nullable = false)
    var deliveredAt: Instant = Instant.now(),
    @Enumerated(EnumType.STRING)
    @Column(length = 24)
    var reason: RecommendationReason? = null
)
