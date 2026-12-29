package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(
    name = "video_impressions",
    indexes = [
        Index(name = "idx_video_impressions_user", columnList = "user_id"),
        Index(name = "idx_video_impressions_video", columnList = "video_id"),
        Index(name = "idx_video_impressions_shown_at", columnList = "shown_at")
    ]
)
class VideoImpression(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,

    @Column(name = "user_id")
    var userId: Long? = null,

    @Column(name = "video_id", nullable = false)
    var videoId: Long,

    @Column(nullable = false, length = 40)
    var surface: String = "feed",

    @Column(name = "shown_at", nullable = false)
    var shownAt: Instant = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS),

    @Column(name = "algorithm_version", length = 24)
    var algorithmVersion: String? = null,

    @Column(length = 12)
    var outcome: String? = null,

    @Enumerated(EnumType.STRING)
    @Column(length = 24)
    var reason: RecommendationReason? = null,

    @Column(name = "event_id")
    var eventId: java.util.UUID? = null,

    @Column(name = "watched_at_show")
    var watchedAtShow: Double? = null
)
