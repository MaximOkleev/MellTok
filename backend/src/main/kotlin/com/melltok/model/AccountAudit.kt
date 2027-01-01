package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

enum class AccountAction {
    ROLE_ADMIN, ROLE_USER, DELETE_ACCOUNT, FACTOR_CONFIRMED, FACTOR_DISABLED, REVOKE_OTHERS,
    VIDEO_UPLOAD, VIDEO_ACTIVE, VIDEO_HIDDEN, VIDEO_QUARANTINED, VIDEO_DELETE, VIDEO_EDIT
}

// No FK: the limited audit record survives deletion of the target account.
@Entity
@Table(name = "account_audit")
class AccountAudit(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long = 0,
    @Column(name = "actor_id", nullable = false) var actorId: Long,
    @Column(name = "target_id", nullable = false) var targetId: Long,
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 32) var action: AccountAction,
    @Column(name = "occurred_at", nullable = false) var occurredAt: Instant = Instant.now()
)
