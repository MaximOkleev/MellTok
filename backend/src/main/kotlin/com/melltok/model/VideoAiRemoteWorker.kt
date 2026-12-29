package com.melltok.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "video_ai_remote_workers")
class VideoAiRemoteWorker(
    @Id @Column(length = 64)
    var id: String = "",
    @Column(nullable = false)
    var lastSeenAt: Instant = Instant.now(),
    @Column(length = 24) var workerVersion: String? = null,
    var modelAvailable: Boolean? = null
)
