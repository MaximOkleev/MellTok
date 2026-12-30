package com.melltok.dto

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min

data class AccessModeDto(val closedAccess: Boolean, val offlineAllowed: Boolean)

data class CreateInvitationRequest(
    @field:Min(1) @field:Max(168) val validHours: Int = 24,
    @field:Min(1) @field:Max(20) val maxUses: Int = 1
)

data class InvitationDto(
    val id: Long, val createdBy: Long, val createdAt: String, val expiresAt: String,
    val maxUses: Int, val usedCount: Int, val revokedAt: String?, val revokedBy: Long?, val active: Boolean
)

data class CreatedInvitationDto(val invitation: InvitationDto, val code: String) {
    override fun toString() = "CreatedInvitationDto(invitation=${invitation.id}, code=redacted)"
}
