package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "invitations")
class Invitation(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long = 0,
    @Column(name = "code_hash", nullable = false, unique = true, length = 64) var codeHash: String,
    @Column(name = "created_by", nullable = false) var createdBy: Long,
    @Column(name = "created_at", nullable = false) var createdAt: Instant = Instant.now(),
    @Column(name = "expires_at", nullable = false) var expiresAt: Instant,
    @Column(name = "max_uses", nullable = false) var maxUses: Int,
    @Column(name = "used_count", nullable = false) var usedCount: Int = 0,
    @Column(name = "revoked_at") var revokedAt: Instant? = null,
    @Column(name = "revoked_by") var revokedBy: Long? = null
)
