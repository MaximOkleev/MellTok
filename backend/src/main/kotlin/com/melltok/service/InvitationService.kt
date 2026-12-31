package com.melltok.service

import com.melltok.dto.CreatedInvitationDto
import com.melltok.dto.CreateInvitationRequest
import com.melltok.dto.InvitationDto
import com.melltok.exception.ForbiddenException
import com.melltok.exception.NotFoundException
import com.melltok.model.Invitation
import com.melltok.repository.InvitationRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.HexFormat

@Service
class InvitationService(private val invites: InvitationRepository) {
    private val random = SecureRandom()
    private val codeFormat = Regex("[A-Za-z0-9_-]{43}")

    private fun hash(code: String): String = HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(code.toByteArray(Charsets.UTF_8)))

    private fun Invitation.active(now: Instant) = revokedAt == null && expiresAt.isAfter(now) && usedCount < maxUses

    private fun Invitation.dto(now: Instant) = InvitationDto(id, createdBy, createdAt.toString(), expiresAt.toString(),
        maxUses, usedCount, revokedAt?.toString(), revokedBy, active(now))

    @Transactional
    fun create(actor: Long, request: CreateInvitationRequest): CreatedInvitationDto {
        require(request.validHours in 1..168 && request.maxUses in 1..20)
        val code = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val now = Instant.now()
        val invite = invites.saveAndFlush(Invitation(codeHash = hash(code), createdBy = actor, createdAt = now,
            expiresAt = now.plus(request.validHours.toLong(), ChronoUnit.HOURS), maxUses = request.maxUses))
        return CreatedInvitationDto(invite.dto(now), code)
    }

    @Transactional(readOnly = true)
    fun list(): List<InvitationDto> = Instant.now().let { now -> invites.findTop200ByOrderByIdDesc().map { it.dto(now) } }

    @Transactional
    fun revoke(id: Long, actor: Long): InvitationDto {
        val invite = invites.lockById(id) ?: throw NotFoundException("Invitation not found")
        val now = Instant.now()
        if (invite.revokedAt == null) {
            invite.revokedAt = now
            invite.revokedBy = actor
        }
        return invite.dto(now)
    }

    // Consumed within the registration transaction. Any failed registration rolls back the use.
    @Transactional(propagation = Propagation.MANDATORY)
    fun consume(code: String?) {
        val normalized = code?.trim()?.takeIf(codeFormat::matches)
            ?: throw ForbiddenException("A valid invitation is required")
        val invite = invites.lockByHash(hash(normalized)) ?: throw ForbiddenException("A valid invitation is required")
        if (!invite.active(Instant.now())) throw ForbiddenException("A valid invitation is required")
        invite.usedCount++
    }
}
