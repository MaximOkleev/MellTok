package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(
    name = "video_favorites",
    uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "video_id"])],
    indexes = [Index(name = "idx_video_favorites_user_video", columnList = "user_id,video_id")]
)
class VideoFavorite(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,

    @Column(name = "user_id", nullable = false)
    var userId: Long,

    @Column(name = "video_id", nullable = false)
    var videoId: Long,

    @Column(nullable = false)
    var createdAt: Instant = Instant.now()
)
