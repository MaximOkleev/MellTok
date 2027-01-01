package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

enum class UserRole {
    ADMIN,
    USER
}

@Entity
@Table(name = "users")
class User(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,

    @Column(nullable = false, unique = true)
    var username: String,

    @Column(nullable = false)
    var passwordHash: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var role: UserRole = UserRole.USER,

    @Column(nullable = false)
    var createdAt: Instant = Instant.now(),

    @Column(nullable = false)
    var tokenVersion: Long = 0,

    @Column(name = "preferences_reset_at")
    var preferencesResetAt: Instant? = null,

    @get:com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "mfa_secret", length = 256)
    var mfaSecret: String? = null,

    @get:com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "mfa_recovery", length = 768)
    var mfaRecovery: String? = null,

    @get:com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "mfa_step")
    var mfaStep: Long? = null,

    @get:com.fasterxml.jackson.annotation.JsonIgnore
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARBINARY)
    @Column(name = "avatar_jpeg", length = 131072)
    var avatarJpeg: ByteArray? = null
)
