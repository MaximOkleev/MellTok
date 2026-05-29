package com.tgfeed.service

import com.tgfeed.dto.AuthResponse
import com.tgfeed.model.User
import com.tgfeed.model.UserRole
import com.tgfeed.repository.UserRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Service
class AuthService(
    private val userRepository: UserRepository,
    @Value("\${jwt.secret:change-this-long-random-secret}") private val jwtSecret: String,
    @Value("\${admin.username:admin}") private val adminUsername: String,
    @Value("\${admin.password:admin123}") private val adminPassword: String
) {
    private val tokenTtlSeconds = 60L * 60L * 24L

    init {
        if (!userRepository.existsByUsername(adminUsername)) {
            userRepository.save(
                User(
                    username = adminUsername,
                    passwordHash = hashPassword(adminPassword),
                    role = UserRole.ADMIN
                )
            )
        }
    }

    fun register(username: String, password: String): AuthResponse {
        val cleanUsername = username.trim()

        require(cleanUsername.length >= 3) { "Username must be at least 3 characters" }
        require(password.length >= 4) { "Password must be at least 4 characters" }
        require(!userRepository.existsByUsername(cleanUsername)) { "Username already exists" }

        val user = userRepository.save(
            User(
                username = cleanUsername,
                passwordHash = hashPassword(password),
                role = UserRole.USER
            )
        )

        return makeAuthResponse(user)
    }

    fun login(username: String, password: String): AuthResponse {
        val user = userRepository.findByUsername(username.trim())
            ?: throw IllegalArgumentException("Bad username or password")

        if (user.passwordHash != hashPassword(password)) {
            throw IllegalArgumentException("Bad username or password")
        }

        return makeAuthResponse(user)
    }

    fun requireUser(authHeader: String?): User {
        val token = authHeader?.removePrefix("Bearer ")?.trim()
            ?: throw IllegalArgumentException("Missing token")

        val payload = verifyJwt(token)
        val userId = payload["userId"]?.toString()?.toLongOrNull()
            ?: throw IllegalArgumentException("Bad token")

        return userRepository.findById(userId).orElseThrow {
            IllegalArgumentException("User not found")
        }
    }

    fun requireAdmin(authHeader: String?): User {
        val user = requireUser(authHeader)
        if (user.role != UserRole.ADMIN) {
            throw IllegalArgumentException("Admin role required")
        }
        return user
    }

    fun optionalUser(authHeader: String?): User? {
        return try {
            if (authHeader.isNullOrBlank()) null else requireUser(authHeader)
        } catch (_: Exception) {
            null
        }
    }

    fun changePassword(authHeader: String?, oldPassword: String, newPassword: String): AuthResponse {
        val user = requireUser(authHeader)

        require(newPassword.length >= 4) { "New password must be at least 4 characters" }

        if (user.passwordHash != hashPassword(oldPassword)) {
            throw IllegalArgumentException("Old password is incorrect")
        }

        user.passwordHash = hashPassword(newPassword)
        userRepository.save(user)

        return makeAuthResponse(user)
    }

    fun listUsers(authHeader: String?): List<com.tgfeed.dto.AdminUserDto> {
        requireAdmin(authHeader)

        return userRepository.findAllByOrderByCreatedAtDesc().map {
            com.tgfeed.dto.AdminUserDto(
                id = it.id,
                username = it.username,
                role = it.role.name,
                createdAt = it.createdAt.toString()
            )
        }
    }

    fun updateUserRole(authHeader: String?, userId: Long, role: String): com.tgfeed.dto.AdminUserDto {
        requireAdmin(authHeader)

        val user = userRepository.findById(userId).orElseThrow {
            IllegalArgumentException("User not found")
        }

        user.role = UserRole.valueOf(role.uppercase())
        userRepository.save(user)

        return com.tgfeed.dto.AdminUserDto(
            id = user.id,
            username = user.username,
            role = user.role.name,
            createdAt = user.createdAt.toString()
        )
    }

    fun deleteUser(authHeader: String?, userId: Long) {
        val admin = requireAdmin(authHeader)

        require(admin.id != userId) { "You cannot delete yourself" }

        if (!userRepository.existsById(userId)) {
            throw IllegalArgumentException("User not found")
        }

        userRepository.deleteById(userId)
    }

    private fun makeAuthResponse(user: User): AuthResponse {
        val expiresAt = Instant.now().epochSecond + tokenTtlSeconds
        val token = createJwt(
            mapOf(
                "userId" to user.id,
                "username" to user.username,
                "role" to user.role.name,
                "exp" to expiresAt
            )
        )

        return AuthResponse(
            token = token,
            username = user.username,
            role = user.role.name,
            expiresAt = expiresAt
        )
    }

    private fun hashPassword(password: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(password.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun createJwt(payload: Map<String, Any>): String {
        val headerJson = """{"alg":"HS256","typ":"JWT"}"""
        val payloadJson = payload.entries.joinToString(prefix = "{", postfix = "}") {
            val value = it.value
            if (value is Number) """"${it.key}":$value""" else """"${it.key}":"$value""""
        }

        val header = base64Url(headerJson)
        val body = base64Url(payloadJson)
        val signature = sign("$header.$body")

        return "$header.$body.$signature"
    }

    private fun verifyJwt(token: String): Map<String, Any> {
        val parts = token.split(".")
        require(parts.size == 3) { "Bad token" }

        val expected = sign("${parts[0]}.${parts[1]}")
        require(expected == parts[2]) { "Bad token signature" }

        val json = String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)

        val map = Regex(""""([^"]+)":("[^"]*"|\d+)""")
            .findAll(json)
            .associate {
                val key = it.groupValues[1]
                val raw = it.groupValues[2]
                val value: Any = if (raw.startsWith("\"")) raw.trim('"') else raw.toLong()
                key to value
            }

        val exp = map["exp"] as? Long ?: throw IllegalArgumentException("Bad token")
        require(Instant.now().epochSecond < exp) { "Token expired" }

        return map
    }

    private fun sign(data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(jwtSecret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(mac.doFinal(data.toByteArray(StandardCharsets.UTF_8)))
    }

    private fun base64Url(value: String): String {
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(value.toByteArray(StandardCharsets.UTF_8))
    }
}