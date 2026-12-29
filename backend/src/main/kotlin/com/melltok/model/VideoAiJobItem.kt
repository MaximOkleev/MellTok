package com.melltok.model

import jakarta.persistence.*
import org.hibernate.annotations.OnDelete
import org.hibernate.annotations.OnDeleteAction

enum class VideoAiItemStatus { PENDING, RUNNING, READY, UNKNOWN, FAILED, SKIPPED }

@Entity
@Table(name = "video_ai_job_items", uniqueConstraints = [
    UniqueConstraint(name = "uk_video_ai_job_items_job_video", columnNames = ["job_id", "video_id"])
])
class VideoAiJobItem(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    var job: VideoAiJob = VideoAiJob(),
    @Column(name = "video_id", nullable = false)
    var videoId: Long = 0,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: VideoAiItemStatus = VideoAiItemStatus.PENDING,
    @Column(nullable = false)
    var failures: Int = 0,
    @Column(length = 255)
    var mediaName: String? = null,
    @Column(length = 64)
    var mediaHash: String? = null,
    var mediaSize: Long? = null,
    @Column(length = 64)
    var error: String? = null,
    @org.hibernate.annotations.UpdateTimestamp var changedAt: java.time.Instant? = null
)
