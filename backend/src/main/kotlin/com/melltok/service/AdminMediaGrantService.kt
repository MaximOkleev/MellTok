package com.melltok.service

import com.melltok.exception.UnauthorizedException
import com.melltok.model.UserRole
import com.melltok.repository.UserSessionRepository
import org.springframework.stereotype.Service
import org.springframework.scheduling.annotation.Scheduled
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Service
class AdminMediaGrantService(private val sessions: UserSessionRepository) {
    private data class Grant(val videoId: Long, val sessionId: UUID, val expiresAt: Instant)

    private val random = SecureRandom()
    private val grants = ConcurrentHashMap<String, Grant>()
    private val ttl = Duration.ofMinutes(15)

    fun issue(videoId: Long, sessionId: UUID): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val now = Instant.now()
        grants[token] = Grant(videoId, sessionId, now.plus(ttl))
        if (grants.size > 10_000) grants.entries.removeIf { !it.value.expiresAt.isAfter(now) }
        return token
    }

    fun requireValid(token: String?, videoId: Long, expectedSession: UUID? = null) {
        val grant = token?.takeIf { it.length in 40..64 }?.let(grants::get)
        val now = Instant.now()
        if (grant == null || grant.videoId != videoId || !grant.expiresAt.isAfter(now) ||
            !sessions.existsByIdAndAccountRoleAndExpiresAtAfter(grant.sessionId, UserRole.ADMIN, now)) {
            if (token != null) grants.remove(token)
            throw UnauthorizedException("Admin media access expired")
        }
        if (expectedSession != null && grant.sessionId != expectedSession) throw UnauthorizedException("Admin media access expired")
    }

    @Scheduled(fixedDelay = 3_600_000L)
    fun cleanupExpired(): Int {
        val now = Instant.now()
        val before = grants.size
        grants.entries.removeIf { !it.value.expiresAt.isAfter(now) }
        return before - grants.size
    }
}
