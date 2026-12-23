package com.melltok.service

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

import com.melltok.dto.AdminUserDto
import com.melltok.dto.AuthResponse
import com.melltok.dto.CurrentUserDto
import com.melltok.exception.ConflictException
import com.melltok.exception.ForbiddenException
import com.melltok.exception.NotFoundException
import com.melltok.exception.UnauthorizedException
import com.melltok.exception.ValidationException
import com.melltok.model.User
import com.melltok.model.UserRole
import com.melltok.repository.UserRepository
import com.melltok.repository.AdminGuardRepository
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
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
    private val adminGuard: AdminGuardRepository,
    private val entityManager: EntityManager,
    @Value("\${jwt.secret}") private val jwtSecret: String,
    @Value("\${jwt.ttl-seconds:86400}") private val tokenTtlSeconds: Long,
    @Value("\${admin.username:}") private val adminUsername: String,
    @Value("\${admin.password:}") private val adminPassword: String
) {
    private val passwordEncoder = BCryptPasswordEncoder(10)
    private val jsonMapper = jacksonObjectMapper()

    private fun validatePasswordBytes(password: String) {
        if (password.toByteArray(StandardCharsets.UTF_8).size > 72) {
            throw ValidationException("Password must not exceed 72 UTF-8 bytes")
        }
    }

    @PostConstruct
    fun validateConfigurationAndBootstrapAdmin() {
        require(jwtSecret.length >= 32) { "JWT_SECRET must contain at least 32 characters" }
        require(tokenTtlSeconds in 300..2_592_000) { "JWT_TTL_SECONDS must be between 5 minutes and 30 days" }

        val username = adminUsername.trim()
        if (username.isBlank() && adminPassword.isBlank()) return
        require(username.length in 3..50) { "ADMIN_USERNAME must contain 3-50 characters" }
        require(adminPassword.length >= 12) { "ADMIN_PASSWORD must contain at least 12 characters" }
        validatePasswordBytes(adminPassword)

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
        validatePasswordBytes(password)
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
        validatePasswordBytes(password)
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
        val request = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request
        // A different tab may have replaced the cookie since this page loaded.
        val expected = request?.getHeader("X-MellTok-User")
        if (expected != null && expected != userId.toString()) throw UnauthorizedException("Account changed")
        request?.setAttribute("userId", userId)

        val user = userRepository.findById(userId).orElseThrow {
            UnauthorizedException("User no longer exists")
        }
        if (payload["tokenVersion"] != user.tokenVersion) throw UnauthorizedException("Token revoked")
        return user
    }

    fun requireAdmin(authHeader: String?): User {
        val user = requireUser(authHeader)
        if (user.role != UserRole.ADMIN) throw ForbiddenException("Admin role required")
        return user
    }

    fun optionalUser(authHeader: String?): User? = if (authHeader.isNullOrBlank()) null else requireUser(authHeader)

    fun currentUser(authHeader: String?): CurrentUserDto {
        val user = requireUser(authHeader)
        return CurrentUserDto(
            id = user.id,
            username = user.username,
            role = user.role.name,
            createdAt = user.createdAt.toString()
        )
    }

    @Transactional
    fun onboarding(authHeader: String?, interests: List<String>): Map<String, Any> {
        val user = requireUser(authHeader)
        val seeded = preferenceService.seedOnboarding(user, interests)
        return mapOf("ok" to true, "seeded" to seeded)
    }

    @Transactional
    fun changePassword(authHeader: String?, oldPassword: String, newPassword: String): AuthResponse {
        validatePasswordBytes(oldPassword)
        validatePasswordBytes(newPassword)
        val user = requireUser(authHeader)
        // Refresh after acquiring the row lock so concurrent password changes cannot
        // both validate against the old password/version from the persistence context.
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE)
        requireUser(authHeader)
        val oldMatches = if (user.passwordHash.startsWith("$2")) {
            passwordEncoder.matches(oldPassword, user.passwordHash)
        } else {
            constantTimeEquals(user.passwordHash, legacyHash(oldPassword))
        }
        if (!oldMatches) throw UnauthorizedException("Old password is incorrect")
        if (oldPassword == newPassword) throw ValidationException("New password must differ from the old password")

        user.passwordHash = passwordEncoder.encode(newPassword)
        user.tokenVersion += 1
        userRepository.save(user)
        return makeAuthResponse(user)
    }

    fun listUsers(authHeader: String?): List<AdminUserDto> {
        requireAdmin(authHeader)
        return userRepository.findAllByOrderByCreatedAtDesc().map(::toAdminDto)
    }

    @Transactional
    fun updateUserRole(authHeader: String?, userId: Long, role: String): AdminUserDto {
        lockAdminMutation(authHeader)
        val user = userRepository.findById(userId).orElseThrow { NotFoundException("User not found") }
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE)
        val newRole = runCatching { UserRole.valueOf(role.uppercase()) }
            .getOrElse { throw ValidationException("Unknown role") }
        if (newRole != UserRole.ADMIN) protectLastAdmin(user)
        user.role = newRole
        return toAdminDto(userRepository.save(user))
    }

    @Transactional
    fun deleteUser(authHeader: String?, userId: Long) {
        lockAdminMutation(authHeader)
        val user = userRepository.findById(userId).orElseThrow { NotFoundException("User not found") }
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE)
        protectLastAdmin(user)
        userDataService.deleteUserData(userId)
        userRepository.deleteById(userId)
    }

    @Transactional
    fun deleteOwnAccount(authHeader: String?) {
        val current = requireUser(authHeader)
        checkNotNull(adminGuard.lockGuard()) { "Admin guard migration has not been applied" }
        entityManager.detach(current)
        val user = requireUser(authHeader)
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE)
        requireUser(authHeader)
        protectLastAdmin(user)
        userDataService.deleteUserData(user.id)
        userRepository.delete(user)
    }

    private fun lockAdminMutation(authHeader: String?): User {
        val admin = requireAdmin(authHeader)
        checkNotNull(adminGuard.lockGuard()) { "Admin guard migration has not been applied" }
        entityManager.detach(admin)
        // Recheck both token and role after any preceding mutation commits.
        return requireAdmin(authHeader)
    }

    private fun protectLastAdmin(user: User) {
        if (user.role == UserRole.ADMIN && userRepository.countByRole(UserRole.ADMIN) <= 1) {
            throw ConflictException("Cannot remove the last administrator")
        }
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
                "tokenVersion" to user.tokenVersion,
                "exp" to expiresAt
            )
        )
        return AuthResponse(token, user.id, user.username, user.role.name, expiresAt)
    }

    private fun legacyHash(password: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(password.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun createJwt(payload: Map<String, Any>): String {
        val header = base64Url("""{"alg":"HS256","typ":"JWT"}""")
        val body = base64Url(jsonMapper.writeValueAsString(payload))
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
        val body = runCatching { jsonMapper.readTree(json) }
            .getOrElse { throw UnauthorizedException("Bad token") }
        val expiry = body?.get("exp") ?: throw UnauthorizedException("Bad token")
        val id = body.get("userId") ?: throw UnauthorizedException("Bad token")
        if (!expiry.isIntegralNumber || !expiry.canConvertToLong() ||
            !id.isIntegralNumber || !id.canConvertToLong() || id.asLong() <= 0) {
            throw UnauthorizedException("Bad token")
        }
        val exp = expiry.asLong()
        if (Instant.now().epochSecond >= exp) throw UnauthorizedException("Token expired")
        val version = body.get("tokenVersion")
        if (version != null && (!version.isIntegralNumber || !version.canConvertToLong() || version.asLong() < 0)) {
            throw UnauthorizedException("Bad token")
        }
        // Tokens issued before V8 remain valid until the first password change.
        return mapOf("userId" to id.asLong(), "exp" to exp, "tokenVersion" to (version?.asLong() ?: 0L))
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
