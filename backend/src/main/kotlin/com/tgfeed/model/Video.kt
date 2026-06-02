package com.tgfeed.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "videos")
class Video(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Column(unique = true)
    var telegramMessageId: Long? = null,

    @Column(nullable = false)
    var storedFileName: String = "",

    var previewFileName: String? = null,
    var originalFileName: String? = null,
    var sourceChatId: String? = null,
    var sizeBytes: Long? = null,
    var durationSec: Int? = null,

    @Column(columnDefinition = "TEXT")
    var caption: String? = null,

    var views: Long = 0,
    var likes: Long = 0,
    var category: String? = null,

    @Column(columnDefinition = "TEXT")
    var tags: String? = null,

    var createdAt: Instant = Instant.now()
)
