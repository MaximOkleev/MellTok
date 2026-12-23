package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

enum class PreferenceType {
    CATEGORY,
    TAG
}

@Entity
@Table(
    name = "user_preferences",
    uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "type", "value"])],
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

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var type: PreferenceType,

    @Column(nullable = false, length = 100)
    var value: String,

    @Column(nullable = false)
    var score: Int = 0,

    @Column(nullable = false)
    var selected: Boolean = false,

    @Column(name = "decay_period_days", nullable = false)
    var decayPeriodDays: Double = 21.0,

    @Column(nullable = false)
    var updatedAt: Instant = Instant.now()
)
