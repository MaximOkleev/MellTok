package com.melltok.model

import jakarta.persistence.*
import org.hibernate.annotations.OnDelete
import org.hibernate.annotations.OnDeleteAction
import java.time.Instant
import java.util.UUID

// Existence of this row is required in addition to the signed JWT. Never persist the JWT.
@Entity
@Table(name = "user_sessions")
class UserSession(
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    var id: UUID? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    var account: User,

    @Column(nullable = false, length = 80)
    var device: String,

    @Column(nullable = false)
    var createdAt: Instant,

    @Column(nullable = false)
    var expiresAt: Instant
)
