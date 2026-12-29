package com.melltok.model

import jakarta.persistence.*
import org.hibernate.annotations.DynamicUpdate
import java.time.Instant

enum class VideoStatus {
    ACTIVE,
    HIDDEN,
    QUARANTINED,
    DELETED
}

enum class VideoProcessingStatus {
    PROCESSING,
    READY,
    FAILED
}

enum class VideoAiStatus { PENDING, RUNNING, READY, UNKNOWN, FAILED }

enum class MetadataSource {
    IMPORT,
    AI,
    MANUAL
}

@Entity
@DynamicUpdate
@Table(
    name = "videos",
    indexes = [
        Index(name = "idx_videos_created_at", columnList = "created_at"),
        Index(name = "idx_videos_category", columnList = "category"),
        Index(name = "idx_videos_status", columnList = "status"),
        Index(name = "idx_videos_processing_status", columnList = "processing_status")
    ]
)
class Video(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Column(unique = true)
    var telegramMessageId: Long? = null,

    @Column(nullable = false)
    var storedFileName: String = "",

    var previewFileName: String? = null,
    var thumbnailSheetFileName: String? = null,
    var originalFileName: String? = null,
    var sourceChatId: String? = null,
    var sourceMessageUrl: String? = null,
    @Column(length = 255) var sourceAuthor: String? = null,
    @Column(length = 16) var publicationRights: String? = null,
    var sizeBytes: Long? = null,
    var durationSec: Int? = null,

    @Column(unique = true, length = 64)
    var fileHash: String? = null,

    @Column(columnDefinition = "TEXT")
    var caption: String? = null,

    var views: Long = 0,
    var likes: Long = 0,
    var category: String? = null,

    @Column(columnDefinition = "TEXT")
    var tags: String? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: VideoStatus = VideoStatus.ACTIVE,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var processingStatus: VideoProcessingStatus = VideoProcessingStatus.READY,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var categorySource: MetadataSource = MetadataSource.IMPORT,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var tagsSource: MetadataSource = MetadataSource.IMPORT,

    @Column(length = 24) var uploadReview: String? = null,
    var uploadApprovedAt: Instant? = null,
    @Column(length = 90) var visualSignature: String? = null,
    var similarVideoId: Long? = null,
    var uploadWidth: Int? = null,
    var uploadHeight: Int? = null,

    var aiConfidence: Double? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var aiStatus: VideoAiStatus = VideoAiStatus.PENDING,

    @Column(length = 64)
    var aiError: String? = null,

    @Column(columnDefinition = "TEXT")
    var lastProcessingError: String? = null,

    @Column(nullable = false)
    var createdAt: Instant = Instant.now(),

    @Column(nullable = false)
    var updatedAt: Instant = Instant.now(),

    @Column(nullable = false, updatable = false)
    val shuffleKey: Double = kotlin.random.Random.nextDouble()
)
