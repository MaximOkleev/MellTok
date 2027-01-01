package com.melltok.service

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

import com.melltok.dto.AdminUserDto
import com.melltok.dto.AuthResponse
import com.melltok.dto.CurrentUserDto
import com.melltok.dto.SessionDto
import com.melltok.exception.ConflictException
import com.melltok.exception.UsernameTakenException
import com.melltok.exception.AccountInputException
import org.springframework.dao.DataIntegrityViolationException
import java.sql.SQLException
import com.melltok.exception.ForbiddenException
import com.melltok.exception.NotFoundException
import com.melltok.exception.UnauthorizedException
import com.melltok.exception.ValidationException
import com.melltok.model.User
import com.melltok.model.AccountAction
import com.melltok.model.AccountAudit
import com.melltok.model.UserRole
import com.melltok.model.UserSession
import com.melltok.repository.UserSessionRepository
import com.melltok.repository.UserRepository
import com.melltok.repository.AdminGuardRepository
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private data class SessionClaims(val userId: Long, val sessionId: UUID, val version: Long)
data class ActiveSession(val user: User, val id: UUID)

@Service
class AuthService(
    private val factors: AccountFactors,
    private val accessPolicy: com.melltok.config.AccessPolicy,
    private val invitations: InvitationService,
    private val userRepository: UserRepository,
    private val sessions: UserSessionRepository,
    private val userDataService: UserDataService,
    private val preferenceService: PreferenceService,
    private val adminGuard: AdminGuardRepository,
    private val entityManager: EntityManager,
    @Value("\${jwt.secret}") private val jwtSecret: String,
    @Value("\${jwt.ttl-seconds:2592000}") private val tokenTtlSeconds: Long,
    @Value("\${jwt.admin-ttl-seconds:86400}") private val adminTokenTtlSeconds: Long,
    @Value("\${admin.username:}") private val adminUsername: String,
    @Value("\${admin.password:}") private val adminPassword: String
) {
    private val passwordEncoder = BCryptPasswordEncoder(10)
    private val jsonMapper = jacksonObjectMapper()

    private fun validatePasswordBytes(password: String) {
        if (password.toByteArray(StandardCharsets.UTF_8).size > 72) {
            throw AccountInputException("PASSWORD_TOO_LONG", "Password must not exceed 72 UTF-8 bytes")
        }
    }

    @PostConstruct
    fun validateConfigurationAndBootstrapAdmin() {
        require(jwtSecret.trim().length >= 32) { "JWT_SECRET must contain at least 32 characters" }
        require(tokenTtlSeconds in 300..2_592_000) { "JWT_TTL_SECONDS must be between 5 minutes and 30 days" }
        require(adminTokenTtlSeconds in 300..86_400) { "JWT_ADMIN_TTL_SECONDS must be between 5 minutes and 24 hours" }

        val username = adminUsername.trim()
        if (username.isBlank() && adminPassword.isBlank()) return
        require(username.length in 3..50) { "ADMIN_USERNAME must contain 3-50 characters" }
        require(adminPassword.trim().length >= 12) { "ADMIN_PASSWORD must contain at least 12 characters" }
        validatePasswordBytes(adminPassword)

        if (!userRepository.existsByUsername(username)) {
            userRepository.save(
                User(
                    username = username,
                    passwordHash = checkNotNull(passwordEncoder.encode(adminPassword)),
                    role = UserRole.ADMIN
                )
            )
        }
    }

    @Transactional
    fun register(username: String, password: String, invitation: String? = null): AuthResponse {
        validatePasswordBytes(password)
        val cleanUsername = username.trim()
        if (accessPolicy.closed) invitations.consume(invitation)
        if (userRepository.existsByUsername(cleanUsername)) throw UsernameTakenException()

        val user = try {
            userRepository.saveAndFlush(
                User(
                    username = cleanUsername,
                    passwordHash = checkNotNull(passwordEncoder.encode(password)),
                    role = UserRole.USER
                )
            )
        } catch (e: DataIntegrityViolationException) {
            // The registration transaction must roll back, including invitation consumption.
            // A simultaneous registration can win the users.username unique constraint.
            val unique = generateSequence<Throwable>(e) { it.cause }
                .filterIsInstance<SQLException>().any { it.sqlState == "23505" }
            if (unique) throw UsernameTakenException()
            throw e
        }
        return makeAuthResponse(user)
    }

    @Transactional
    fun login(username: String, password: String, factor: String? = null): AuthResponse {
        validatePasswordBytes(password)
        // Login, password changes and revocations serialize on the same account row.
        val user = userRepository.lockForLogin(username.trim())
            ?: throw UnauthorizedException("Bad username or password")

        val matches = when {
            user.passwordHash.startsWith("$2") -> passwordEncoder.matches(password, user.passwordHash)
            else -> constantTimeEquals(user.passwordHash, legacyHash(password))
        }
        if (!matches) throw UnauthorizedException("Bad username or password")
        if (user.mfaSecret != null && !factors.verify(user, factor.orEmpty()))
            throw UnauthorizedException("Invalid login")

        if (!user.passwordHash.startsWith("$2")) {
            user.passwordHash = checkNotNull(passwordEncoder.encode(password))
            userRepository.save(user)
        }
        return makeAuthResponse(user)
    }

    fun factorStatus(authHeader: String?) = factors.status(requireUser(authHeader))

    private fun audit(actor: Long, target: Long, action: AccountAction) {
        entityManager.persist(AccountAudit(actorId = actor, targetId = target, action = action))
    }

    @Transactional(readOnly = true)
    fun accountAudit(authHeader: String?): List<AccountAudit> {
        requireAdmin(authHeader)
        return entityManager.createQuery("select a from AccountAudit a order by a.id desc", AccountAudit::class.java)
            .setMaxResults(100).resultList
    }

    @Transactional
    fun setupFactor(authHeader: String?, request: com.melltok.dto.FactorRequest): com.melltok.dto.FactorSetup {
        val current = activeSession(authHeader, lock = true)
        val user = current.user
        validatePasswordBytes(request.password)
        if (!passwordEncoder.matches(request.password, user.passwordHash) ||
            (user.mfaSecret != null && !factors.verify(user, request.factor)))
            throw ValidationException("Invalid confirmation")
        return factors.begin(user, current.id)
    }

    @Transactional
    fun confirmFactor(authHeader: String?, code: String) {
        val current = activeSession(authHeader, lock = true)
        factors.confirm(current.user, current.id, code)
        audit(current.user.id, current.user.id, AccountAction.FACTOR_CONFIRMED)
        sessions.revokeOthers(current.user.id, current.id)
    }

    @Transactional
    fun disableFactor(authHeader: String?, request: com.melltok.dto.FactorRequest) {
        val current = activeSession(authHeader, lock = true)
        val user = current.user
        validatePasswordBytes(request.password)
        if (user.mfaSecret == null || !passwordEncoder.matches(request.password, user.passwordHash) ||
            !factors.verify(user, request.factor))
            throw ValidationException("Invalid confirmation")
        factors.disable(user)
        audit(user.id, user.id, AccountAction.FACTOR_DISABLED)
        sessions.revokeOthers(user.id, current.id)
    }

    private fun claims(authHeader: String?): SessionClaims {
        val token = authHeader
            ?.takeIf { it.startsWith("Bearer ") }
            ?.removePrefix("Bearer ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: throw UnauthorizedException("Missing bearer token")

        return verifyJwt(token)
    }

    private fun checkAccount(userId: Long) {
        val request = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request
        // A different tab may have replaced the cookie since this page loaded.
        val expected = request?.getHeader("X-MellTok-User")
        if (expected != null && expected != userId.toString()) throw UnauthorizedException("Account changed")
    }

    private fun activeSession(authHeader: String?, lock: Boolean = false): ActiveSession {
        val jwt = claims(authHeader)
        checkAccount(jwt.userId)
        if (lock) userRepository.lockAccount(jwt.userId) ?: throw UnauthorizedException("User no longer exists")
        val user = sessions.authenticatedUser(jwt.sessionId, jwt.userId, jwt.version, Instant.now())
            ?: throw UnauthorizedException("Session expired or revoked")
        (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request?.setAttribute("userId", user.id)
        return ActiveSession(user, jwt.sessionId)
    }

    fun requireUser(authHeader: String?): User = activeSession(authHeader).user

    fun requireAdminSession(authHeader: String?): ActiveSession {
        val session = activeSession(authHeader)
        if (session.user.role != UserRole.ADMIN) throw ForbiddenException("Admin role required")
        return session
    }

    fun requireAdmin(authHeader: String?): User = requireAdminSession(authHeader).user

    private fun avatarDto(user: User) = com.melltok.dto.AvatarDto(
        user.avatarJpeg?.let { "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(it) })

    @Transactional(readOnly = true)
    fun avatar(authHeader: String?) = avatarDto(requireUser(authHeader))

    @Transactional
    fun updateAvatar(authHeader: String?, input: ByteArray): com.melltok.dto.AvatarDto {
        val user = activeSession(authHeader, lock = true).user
        user.avatarJpeg = AvatarImages.normalize(input)
        return avatarDto(user)
    }

    @Transactional
    fun removeAvatar(authHeader: String?): com.melltok.dto.AvatarDto {
        val user = activeSession(authHeader, lock = true).user
        user.avatarJpeg = null
        return avatarDto(user)
    }

    @Transactional(readOnly = true)
    fun listSessions(authHeader: String?): List<SessionDto> {
        val current = activeSession(authHeader)
        return sessions.findByAccountIdAndExpiresAtAfterOrderByCreatedAtDesc(current.user.id, Instant.now()).map {
            SessionDto(requireNotNull(it.id).toString(), it.id == current.id, it.device,
                it.createdAt.toString(), it.expiresAt.toString())
        }
    }

    @Transactional
    fun logout(authHeader: String?) {
        // Clearing an expired or pre-V15 cookie is safe. A stale tab must not sign out a different account.
        val jwt = try { claims(authHeader) } catch (_: UnauthorizedException) { return }
        checkAccount(jwt.userId)
        userRepository.lockAccount(jwt.userId) ?: return
        sessions.revoke(jwt.userId, jwt.sessionId)
    }

    @Transactional
    fun revokeOtherSessions(authHeader: String?) {
        val current = activeSession(authHeader, lock = true)
        if (sessions.revokeOthers(current.user.id, current.id) > 0) {
            audit(current.user.id, current.user.id, AccountAction.REVOKE_OTHERS)
        }
    }

    @Transactional
    fun revokeSession(authHeader: String?, id: String) {
        val current = activeSession(authHeader, lock = true)
        val other = runCatching { UUID.fromString(id) }.getOrNull()
            ?: throw ValidationException("Invalid session id")
        if (current.id == other) throw ValidationException("Use logout to close the current session")
        if (sessions.revoke(current.user.id, other) == 0) throw NotFoundException("Session not found")
    }

    @Scheduled(fixedDelay = 3_600_000L)
    @Transactional
    fun expireSessions() {
        sessions.expire(Instant.now())
    }

    fun optionalUser(authHeader: String?): User? = if (authHeader.isNullOrBlank()) null else requireUser(authHeader)

    fun currentUser(authHeader: String?): CurrentUserDto {
        val active = activeSession(authHeader)
        val user = active.user
        val session = sessions.findById(active.id).orElseThrow { UnauthorizedException("Session expired or revoked") }
        return CurrentUserDto(
            id = user.id,
            username = user.username,
            role = user.role.name,
            createdAt = user.createdAt.toString(),
            expiresAt = session.expiresAt.epochSecond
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
        val user = activeSession(authHeader, lock = true).user
        val oldMatches = if (user.passwordHash.startsWith("$2")) {
            passwordEncoder.matches(oldPassword, user.passwordHash)
        } else {
            constantTimeEquals(user.passwordHash, legacyHash(oldPassword))
        }
        if (!oldMatches) throw AccountInputException("OLD_PASSWORD_INVALID", "Old password is incorrect")
        if (oldPassword == newPassword) throw AccountInputException("PASSWORD_UNCHANGED", "New password must differ from the old password")

        user.passwordHash = checkNotNull(passwordEncoder.encode(newPassword))
        user.tokenVersion += 1
        sessions.revokeAll(user.id)
        userRepository.save(user)
        return makeAuthResponse(user)
    }

    fun listUsers(authHeader: String?): List<AdminUserDto> {
        requireAdmin(authHeader)
        return userRepository.findAllByOrderByCreatedAtDesc().map(::toAdminDto)
    }

    @Transactional
    fun updateUserRole(authHeader: String?, userId: Long, role: String): AdminUserDto {
        val actor = lockAdminMutation(authHeader)
        val user = userRepository.findById(userId).orElseThrow { NotFoundException("User not found") }
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE)
        val newRole = runCatching { UserRole.valueOf(role.uppercase()) }
            .getOrElse { throw ValidationException("Unknown role") }
        if (user.role == newRole) return toAdminDto(user)
        if (newRole != UserRole.ADMIN) protectLastAdmin(user)
        user.role = newRole
        audit(actor.id, userId, if (newRole == UserRole.ADMIN) AccountAction.ROLE_ADMIN else AccountAction.ROLE_USER)
        // A privilege change requires fresh sign-in on every device. Revoking the
        // sessions also retires the short-lived media grants bound to them.
        user.tokenVersion += 1
        sessions.revokeAll(user.id)
        return toAdminDto(userRepository.save(user))
    }

    @Transactional
    fun deleteUser(authHeader: String?, userId: Long) {
        val actor = lockAdminMutation(authHeader)
        val user = userRepository.findById(userId).orElseThrow { NotFoundException("User not found") }
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE)
        protectLastAdmin(user)
        userDataService.deleteUserData(userId)
        audit(actor.id, userId, AccountAction.DELETE_ACCOUNT)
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

    private fun deviceLabel(): String {
        // Store only coarse device hints, never raw headers or network addresses.
        val agent = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)
            ?.request?.getHeader("User-Agent").orEmpty().take(512)
        val browser = when {
            "Edg" in agent -> "Edge"
            "Firefox" in agent || "FxiOS" in agent -> "Firefox"
            "OPR/" in agent -> "Opera"
            "Chrome" in agent || "CriOS" in agent -> "Chrome"
            "Safari" in agent -> "Safari"
            else -> null
        }
        val platform = when {
            "Android" in agent -> "Android"
            "iPhone" in agent || "iPad" in agent -> "iOS"
            "Windows" in agent -> "Windows"
            "Macintosh" in agent -> "macOS"
            "Linux" in agent -> "Linux"
            else -> null
        }
        return listOfNotNull(browser, platform).joinToString(" · ").ifEmpty { "Неизвестное устройство" }
    }

    private fun makeAuthResponse(user: User): AuthResponse {
        val now = Instant.now()
        val ttl = if (user.role == UserRole.ADMIN) adminTokenTtlSeconds else tokenTtlSeconds
        val expiresAt = now.epochSecond + ttl
        val session = sessions.save(UserSession(
            account = user, device = deviceLabel(), createdAt = now, expiresAt = Instant.ofEpochSecond(expiresAt)
        ))
        val token = createJwt(
            mapOf(
                "userId" to user.id,
                "sid" to requireNotNull(session.id).toString(),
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

    private fun verifyJwt(token: String): SessionClaims {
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
        val version = body.get("tokenVersion") ?: throw UnauthorizedException("Bad token")
        if (!version.isIntegralNumber || !version.canConvertToLong() || version.asLong() < 0) {
            throw UnauthorizedException("Bad token")
        }
        // Tokens predating V15 have no revocable server-side session and require sign-in.
        val sid = body.get("sid")?.textValue() ?: throw UnauthorizedException("Sign in again")
        val sessionId = runCatching { UUID.fromString(sid) }.getOrNull()
            ?: throw UnauthorizedException("Bad token")
        return SessionClaims(id.asLong(), sessionId, version.asLong())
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
