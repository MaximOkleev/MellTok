package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(
    name = "video_view_events",
    indexes = [
        Index(name = "idx_view_events_video", columnList = "video_id"),
        Index(name = "idx_view_events_user", columnList = "user_id"),
        Index(name = "idx_view_events_watched_at", columnList = "watched_at")
    ]
)
class VideoViewEvent(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,

    @Column(name = "user_id", nullable = false)
    var userId: Long,

    @Column(name = "video_id", nullable = false)
    var videoId: Long,

    @Column(name = "watched_at", nullable = false)
    var watchedAt: Instant = Instant.now(),

    @Column(nullable = false)
    var suspicious: Boolean = false
)
