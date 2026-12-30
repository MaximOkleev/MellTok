package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "telegram_media_receipts", uniqueConstraints = [
    UniqueConstraint(columnNames = ["video_id", "message_id"])
])
class TelegramMediaReceipt(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @Column(nullable = false) var videoId: Long,
    @Column(nullable = false) var messageId: Long,
    var sourceChatId: String? = null,
    @Column(nullable = false) var fileName: String,
    @Column(nullable = false, length = 64) var fileHash: String,
    @Column(nullable = false) var sizeBytes: Long,
    var deletedAt: Instant? = null
)
