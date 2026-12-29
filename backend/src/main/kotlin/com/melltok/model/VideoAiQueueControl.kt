package com.melltok.model

import jakarta.persistence.*

@Entity
@Table(name = "video_ai_queue_control")
class VideoAiQueueControl(
    @Id var id: Int = 1,
    @Column(nullable = false) var paused: Boolean = false
)
