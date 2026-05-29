package com.tgfeed.model

import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(
    name = "video_views",
    indexes = [Index(name = "idx_video_views_user_video", columnList = "userKey, videoId")]
)
class VideoView(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,
    var userKey: String = "anonymous",
    var videoId: Long = 0,
    var watchedAt: Instant = Instant.now()
)
