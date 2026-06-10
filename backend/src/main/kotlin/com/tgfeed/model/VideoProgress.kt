package com.tgfeed.model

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

    @Column(nullable = false)
    var completed: Boolean = false,

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now()
)
