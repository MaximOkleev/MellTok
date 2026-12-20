package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(
    name = "hidden_videos",
    uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "video_id"])],
    indexes = [Index(name = "idx_hidden_videos_user", columnList = "user_id")]
)
class HiddenVideo(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,

    @Column(name = "user_id", nullable = false)
    var userId: Long,

    @Column(name = "video_id", nullable = false)
    var videoId: Long,

    var hiddenCategory: String? = null,
    @Column(columnDefinition = "TEXT")
    var hiddenTags: String? = null,

    @Column(nullable = false)
    var createdAt: Instant = Instant.now()
)
