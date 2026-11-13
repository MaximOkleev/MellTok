package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(
    name = "video_progress",
    uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "video_id"])],
    indexes = [
        Index(name = "idx_video_progress_user_video", columnList = "user_id,video_id"),
        Index(name = "idx_video_progress_updated", columnList = "updated_at")
    ]
)
class VideoProgress(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,

    @Column(name = "user_id", nullable = false)
    var userId: Long,

    @Column(name = "video_id", nullable = false)
    var videoId: Long,

    @Column(name = "position_sec", nullable = false)
    var positionSec: Int = 0,

    @Column(name = "duration_sec")
    var durationSec: Int? = null,

    @Column(name = "max_position_sec", nullable = false)
    var maxPositionSec: Int = 0,

    @Column(name = "watched_sec")
    var watchedSec: Double? = null,

    @Column(nullable = false)
    var completed: Boolean = false,

    @Column(name = "started_at", nullable = false)
    var startedAt: Instant = Instant.now(),

    @Column(name = "completed_at")
    var completedAt: Instant? = null,

    @Column(name = "last_opened_at", nullable = false)
    var lastOpenedAt: Instant = Instant.now(),

    @Column(name = "rewarded_25", nullable = false)
    var rewarded25: Boolean = false,

    @Column(name = "rewarded_50", nullable = false)
    var rewarded50: Boolean = false,

    @Column(name = "rewarded_90", nullable = false)
    var rewarded90: Boolean = false,

    @Column(name = "quick_exit_penalized", nullable = false)
    var quickExitPenalized: Boolean = false,

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now()
)
