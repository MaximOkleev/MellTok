package com.melltok.model

import jakarta.persistence.*

@Entity
@Table(name = "video_user_revisions", uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "video_id"])])
class VideoUserRevision(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long = 0,
    @Column(name = "user_id", nullable = false) var userId: Long,
    @Column(name = "video_id", nullable = false) var videoId: Long,
    @Column(nullable = false) var historyGeneration: Long = 0,
    var progressEventAtMs: Long? = null,
    var likeEventAtMs: Long? = null,
    var favoriteEventAtMs: Long? = null,
    @Column(nullable = false) var countedView: Boolean = false,
    @Column(name = "rewarded25", nullable = false) var rewarded25: Boolean = false,
    @Column(name = "rewarded50", nullable = false) var rewarded50: Boolean = false,
    @Column(name = "rewarded90", nullable = false) var rewarded90: Boolean = false
)
