package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

enum class VideoReportStatus {
    OPEN,
    CLOSED,
    REJECTED
}

@Entity
@Table(
    name = "video_reports",
    indexes = [
        Index(name = "idx_video_reports_video", columnList = "video_id"),
        Index(name = "idx_video_reports_status", columnList = "status")
    ]
)
class VideoReport(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,

    @Column(name = "user_id", nullable = false)
    var userId: Long,

    @Column(name = "video_id", nullable = false)
    var videoId: Long,

    @Column(nullable = false)
    var reason: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: VideoReportStatus = VideoReportStatus.OPEN,

    @Column(nullable = false)
    var createdAt: Instant = Instant.now(),

    var resolvedAt: Instant? = null,

    @Column(length = 500)
    var resolution: String? = null
)
