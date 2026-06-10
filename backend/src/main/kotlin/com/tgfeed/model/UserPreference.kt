package com.tgfeed.model

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(
    name = "user_preferences",
    uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "category"])],
    indexes = [
        Index(name = "idx_user_preferences_user", columnList = "user_id"),
        Index(name = "idx_user_preferences_score", columnList = "score")
    ]
)
class UserPreference(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,

    @Column(name = "user_id", nullable = false)
    var userId: Long,

    @Column(nullable = false)
    var category: String,

    @Column(nullable = false)
    var score: Int = 0,

    @Column(nullable = false)
    var updatedAt: Instant = Instant.now()
)
