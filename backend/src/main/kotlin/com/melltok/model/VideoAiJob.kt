package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

enum class VideoAiJobStatus {
    QUEUED,
    PROCESSING,
    READY,
    FAILED
}

@Entity
@Table(
    name = "video_ai_jobs",
    indexes = [
        Index(name = "idx_video_ai_jobs_status_created", columnList = "status,created_at"),
        Index(name = "idx_video_ai_jobs_lease", columnList = "lease_until")
    ],
    uniqueConstraints = [UniqueConstraint(name = "uk_video_ai_jobs_active_key", columnNames = ["active_key"])]
)
class VideoAiJob(
    @Id
    @Column(length = 36)
    var id: String = "",

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: VideoAiJobStatus = VideoAiJobStatus.QUEUED,

    @Column(name = "video_ids", nullable = false, columnDefinition = "TEXT")
    var videoIds: String = "",

    @Column(nullable = false)
    var reprocess: Boolean = false,

    var requestedBy: Long? = null,
    @Column(length = 36) var batchId: String? = null,

    @Column(name = "active_key", length = 64)
    var activeKey: String? = null,

    @Column(nullable = false)
    var attempts: Int = 0,

    @Column(nullable = false)
    var updatedVideos: Int = 0,

    @Column(columnDefinition = "TEXT")
    var error: String? = null,

    @Column(nullable = false)
    var createdAt: Instant = Instant.now(),

    @Column(nullable = false)
    var updatedAt: Instant = Instant.now(),

    var startedAt: Instant? = null,
    var completedAt: Instant? = null,
    var leaseUntil: Instant? = null,

    @Column(length = 64) var workerId: String? = null,
    @Column(length = 64) var lastCompletedWorker: String? = null,
    var lastCompletedAttempt: Int? = null,
    @Column(length = 64) var lastResultDigest: String? = null
)
