package com.tgfeed.service

import com.tgfeed.dto.AdminUserDto
import com.tgfeed.dto.AuthResponse
import com.tgfeed.exception.ConflictException
import com.tgfeed.exception.ForbiddenException
import com.tgfeed.exception.NotFoundException
import com.tgfeed.exception.UnauthorizedException
import com.tgfeed.exception.ValidationException
import com.tgfeed.model.User
import com.tgfeed.model.UserRole
import com.tgfeed.repository.UserRepository
import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Service
class AuthService(
    private val userRepository: UserRepository,
    private val userDataService: UserDataService,
    private val preferenceService: PreferenceService,
    @Value("\${jwt.secret}") private val jwtSecret: String,
    @Value("\${jwt.ttl-seconds:86400}") private val tokenTtlSeconds: Long,
    @Value("\${admin.username:}") private val adminUsername: String,
    @Value("\${admin.password:}") private val adminPassword: String
) {
    private val passwordEncoder = BCryptPasswordEncoder(10)

    @PostConstruct
    fun validateConfigurationAndBootstrapAdmin() {
        require(jwtSecret.length >= 32) { "JWT_SECRET must contain at least 32 characters" }
        require(tokenTtlSeconds in 300..2_592_000) { "JWT_TTL_SECONDS must be between 5 minutes and 30 days" }

        val username = adminUsername.trim()
        if (username.isBlank() && adminPassword.isBlank()) return
        require(username.length in 3..50) { "ADMIN_USERNAME must contain 3-50 characters" }
        require(adminPassword.length >= 12) { "ADMIN_PASSWORD must contain at least 12 characters" }

        if (!userRepository.existsByUsername(username)) {
            userRepository.save(
                User(
                    username = username,
                    passwordHash = passwordEncoder.encode(adminPassword),
                    role = UserRole.ADMIN
                )
            )
        }
    }

    @Transactional
    fun register(username: String, password: String): AuthResponse {
        val cleanUsername = username.trim()
        if (userRepository.existsByUsername(cleanUsername)) throw ConflictException("Username already exists")

        val user = userRepository.save(
            User(
                username = cleanUsername,
                passwordHash = passwordEncoder.encode(password),
                role = UserRole.USER
            )
        )
        return makeAuthResponse(user)
    }

    @Transactional
    fun login(username: String, password: String): AuthResponse {
        val user = userRepository.findByUsername(username.trim())
            ?: throw UnauthorizedException("Bad username or password")

        val matches = when {
            user.passwordHash.startsWith("$2") -> passwordEncoder.matches(password, user.passwordHash)
            else -> constantTimeEquals(user.passwordHash, legacyHash(password))
        }
        if (!matches) throw UnauthorizedException("Bad username or password")

        if (!user.passwordHash.startsWith("$2")) {
            user.passwordHash = passwordEncoder.encode(password)
            userRepository.save(user)
        }
        return makeAuthResponse(user)
    }

    fun requireUser(authHeader: String?): User {
        val token = authHeader
            ?.takeIf { it.startsWith("Bearer ") }
            ?.removePrefix("Bearer ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: throw UnauthorizedException("Missing bearer token")

        val payload = verifyJwt(token)
        val userId = payload["userId"]?.toString()?.toLongOrNull()
            ?: throw UnauthorizedException("Bad token")
        (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)
            ?.request?.setAttribute("userId", userId)

        return userRepository.findById(userId).orElseThrow {
            UnauthorizedException("User no longer exists")
        }
    }

    fun requireAdmin(authHeader: String?): User {
        val user = requireUser(authHeader)
        if (user.role != UserRole.ADMIN) throw ForbiddenException("Admin role required")
        return user
    }

    fun optionalUser(authHeader: String?): User? = if (authHeader.isNullOrBlank()) null else requireUser(authHeader)

    @Transactional
    fun onboarding(authHeader: String?, interests: List<String>): Map<String, Any> {
        val user = requireUser(authHeader)
        val seeded = preferenceService.seedOnboarding(user, interests)
        return mapOf("ok" to true, "seeded" to seeded)
    }

    @Transactional
    fun changePassword(authHeader: String?, oldPassword: String, newPassword: String): AuthResponse {
        val user = requireUser(authHeader)
        val oldMatches = if (user.passwordHash.startsWith("$2")) {
            passwordEncoder.matches(oldPassword, user.passwordHash)
        } else {
            constantTimeEquals(user.passwordHash, legacyHash(oldPassword))
        }
        if (!oldMatches) throw UnauthorizedException("Old password is incorrect")
        if (oldPassword == newPassword) throw ValidationException("New password must differ from the old password")

        user.passwordHash = passwordEncoder.encode(newPassword)
        userRepository.save(user)
        return makeAuthResponse(user)
    }

    fun listUsers(authHeader: String?): List<AdminUserDto> {
        requireAdmin(authHeader)
        return userRepository.findAllByOrderByCreatedAtDesc().map(::toAdminDto)
    }

    @Transactional
    fun updateUserRole(authHeader: String?, userId: Long, role: String): AdminUserDto {
        requireAdmin(authHeader)
        val user = userRepository.findById(userId).orElseThrow { NotFoundException("User not found") }
        user.role = runCatching { UserRole.valueOf(role.uppercase()) }
            .getOrElse { throw ValidationException("Unknown role") }
        return toAdminDto(userRepository.save(user))
    }

    @Transactional
    fun deleteUser(authHeader: String?, userId: Long) {
        val admin = requireAdmin(authHeader)
        if (admin.id == userId) throw ConflictException("You cannot delete yourself")
        if (!userRepository.existsById(userId)) throw NotFoundException("User not found")
        userDataService.deleteUserData(userId)
        userRepository.deleteById(userId)
    }

    private fun toAdminDto(user: User) = AdminUserDto(
        id = user.id,
        username = user.username,
        role = user.role.name,
        createdAt = user.createdAt.toString()
    )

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
        return AuthResponse(token, user.username, user.role.name, expiresAt)
    }

    private fun legacyHash(password: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(password.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun createJwt(payload: Map<String, Any>): String {
        val header = base64Url("""{"alg":"HS256","typ":"JWT"}""")
        val body = base64Url(payload.entries.joinToString(prefix = "{", postfix = "}") {
            if (it.value is Number) "\"${it.key}\":${it.value}" else "\"${it.key}\":\"${it.value}\""
        })
        return "$header.$body.${sign("$header.$body")}"
    }

    private fun verifyJwt(token: String): Map<String, Any> {
        val parts = token.split(".")
        if (parts.size != 3) throw UnauthorizedException("Bad token")
        if (!constantTimeEquals(sign("${parts[0]}.${parts[1]}"), parts[2])) {
            throw UnauthorizedException("Bad token signature")
        }

        val json = runCatching { String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8) }
            .getOrElse { throw UnauthorizedException("Bad token") }
        val map = Regex(""""([^"]+)":("[^"]*"|\d+)""").findAll(json).associate {
            val raw = it.groupValues[2]
            it.groupValues[1] to if (raw.startsWith('"')) raw.trim('"') else raw.toLong()
        }
        val exp = map["exp"] as? Long ?: throw UnauthorizedException("Bad token")
        if (Instant.now().epochSecond >= exp) throw UnauthorizedException("Token expired")
        return map
    }

    private fun sign(data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(jwtSecret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(data.toByteArray(StandardCharsets.UTF_8)))
    }

    private fun base64Url(value: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun constantTimeEquals(left: String, right: String): Boolean = MessageDigest.isEqual(
        left.toByteArray(StandardCharsets.UTF_8),
        right.toByteArray(StandardCharsets.UTF_8)
    )
}
