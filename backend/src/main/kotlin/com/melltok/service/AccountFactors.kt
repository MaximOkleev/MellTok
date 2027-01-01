package com.melltok.service

import com.melltok.dto.FactorSetup
import com.melltok.exception.ValidationException
import com.melltok.model.User
import dev.samstevens.totp.code.DefaultCodeGenerator
import dev.samstevens.totp.secret.DefaultSecretGenerator
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.security.crypto.encrypt.Encryptors
import org.springframework.stereotype.Service
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Service
class AccountFactors(@Value("\${app.mfa-key:}") private val key: String) {
    private class Pending(val session: UUID, val secret: String, val hashes: String, val expires: Long)
    private val pending = ConcurrentHashMap<Long, Pending>()
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private fun now() = Instant.now().epochSecond
    private fun cipher(user: User) = Encryptors.stronger(key, user.id.toString(16).padStart(16, '0'))
    private fun digest(code: String) = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(code.toByteArray()))

    fun status(user: User) = mapOf("available" to (key.length >= 32), "enabled" to (user.mfaSecret != null))

    @Scheduled(fixedDelay = 60000)
    fun expire() = pending.entries.removeIf { it.value.expires <= now() }

    fun begin(user: User, session: UUID): FactorSetup {
        if (key.length < 32) throw ValidationException("Setup unavailable")
        val secret = DefaultSecretGenerator().generate()
        val codes = List(8) { encoder.encodeToString(ByteArray(18).also(random::nextBytes)) }
        pending[user.id] = Pending(session, secret, codes.joinToString(",") { digest(it) }, now() + 300)
        return FactorSetup(secret, codes)
    }

    private fun step(secret: String, code: String, previous: Long?): Long? {
        if (!code.matches(Regex("[0-9]{6}"))) return null
        val current = now() / 30
        val generator = DefaultCodeGenerator()
        return (current + 1 downTo current - 1).firstOrNull {
            it > (previous ?: -1) && MessageDigest.isEqual(generator.generate(secret, it).toByteArray(), code.toByteArray())
        }
    }

    fun confirm(user: User, session: UUID, code: String) {
        val setup = pending[user.id]?.takeIf { it.session == session && it.expires > now() }
            ?: throw ValidationException("Setup expired")
        val used = step(setup.secret, code, null) ?: throw ValidationException("Invalid code")
        if (!pending.remove(user.id, setup)) throw ValidationException("Setup expired")
        user.mfaSecret = encoder.encodeToString(cipher(user).encrypt(setup.secret.toByteArray()))
        user.mfaRecovery = setup.hashes
        user.mfaStep = used
    }

    fun disable(user: User) {
        pending.remove(user.id)
        user.mfaSecret = null
        user.mfaRecovery = null
        user.mfaStep = null
    }

    // AuthService holds the account row lock until the login transaction commits.
    fun verify(user: User, code: String): Boolean {
        if (code.length == 24) {
            val hashes = user.mfaRecovery?.split(',') ?: return false
            val matched = hashes.firstOrNull { MessageDigest.isEqual(it.toByteArray(), digest(code).toByteArray()) }
                ?: return false
            user.mfaRecovery = (hashes - matched).joinToString(",")
            return true
        }
        if (key.length < 32 || code.length != 6) return false
        val secret = runCatching {
            String(cipher(user).decrypt(Base64.getUrlDecoder().decode(user.mfaSecret)))
        }.getOrNull() ?: return false
        user.mfaStep = step(secret, code, user.mfaStep) ?: return false
        return true
    }
}
