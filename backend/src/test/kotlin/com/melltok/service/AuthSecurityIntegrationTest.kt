package com.melltok.service

import com.melltok.exception.ConflictException
import com.melltok.exception.UnauthorizedException
import com.melltok.exception.ValidationException
import com.melltok.model.AdminGuard
import com.melltok.model.UserRole
import com.melltok.repository.AdminGuardRepository
import com.melltok.repository.UserRepository
import com.melltok.repository.UserSessionRepository
import com.melltok.repository.UserPreferenceRepository
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.http.MediaType
import jakarta.servlet.http.Cookie
import java.time.Instant
import java.util.UUID
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@SpringBootTest(properties = ["app.mfa-key=integration-only-no-production-secret"])
@AutoConfigureMockMvc
class AuthSecurityIntegrationTest @Autowired constructor(
    private val auth: AuthService,
    private val users: UserRepository,
    private val sessions: UserSessionRepository,
    private val guard: AdminGuardRepository,
    private val mvc: MockMvc,
    private val preferences: UserPreferenceRepository
) {
    @BeforeEach
    fun prepare() {
        users.deleteAll()
        // Tests use Hibernate create-drop; production gets this singleton from V8.
        guard.saveAndFlush(AdminGuard())
    }

    private fun account(name: String, admin: Boolean = false): Pair<Long, String> {
        auth.register(name, "old-password-123")
        val user = users.findByUsername(name)!!
        if (admin) { user.role = UserRole.ADMIN; users.saveAndFlush(user) }
        return user.id to "Bearer ${auth.login(name, "old-password-123").token}"
    }

    @Test
    fun `password change revokes old tokens but preserves new login and unrelated users`() {
        val (id, token) = account("password-owner")
        val (_, otherToken) = account("password-other")
        val secondToken = "Bearer ${auth.login("password-owner", "old-password-123").token}"
        assertThrows(ValidationException::class.java) { auth.changePassword(token, "wrong", "new-password-123") }
        assertEquals(id, auth.requireUser(token).id)
        val changed = auth.changePassword(token, "old-password-123", "new-password-123")
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(token) }
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(secondToken) }
        assertEquals(id, auth.requireUser("Bearer ${changed.token}").id)
        assertTrue(auth.listSessions("Bearer ${changed.token}").single().current)
        assertNotNull(auth.requireUser(otherToken))
        assertThrows(UnauthorizedException::class.java) { auth.login("password-owner", "old-password-123") }
        assertEquals(id, auth.requireUser("Bearer ${auth.login("password-owner", "new-password-123").token}").id)
    }

    private fun signedToken(id: Long, version: String = ""): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
        val payload = encoder.encodeToString("""{"userId":$id,"exp":${java.time.Instant.now().epochSecond + 3600}$version}""".toByteArray())
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec("test-only-secret-that-is-at-least-thirty-two-characters".toByteArray(), "HmacSHA256"))
        return "Bearer $header.$payload.${encoder.encodeToString(mac.doFinal("$header.$payload".toByteArray()))}"
    }

    @Test
    fun `old untracked tokens and malformed versions cannot authenticate`() {
        val (id, token) = account("legacy-owner")
        val legacy = signedToken(id)
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(legacy) }
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(signedToken(id, ",\"tokenVersion\":0")) }
        val sid = auth.listSessions(token).single { it.current }.id
        for (value in listOf("null", "-1", "0.5", "\"0\"", "9223372036854775808")) {
            assertThrows(UnauthorizedException::class.java) {
                auth.requireUser(signedToken(id, ",\"sid\":\"$sid\",\"tokenVersion\":$value"))
            }
        }
        auth.changePassword(token, "old-password-123", "new-password-123")
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(legacy) }
    }

    @Test
    fun `admin factor requires confirmation in same session and consumes each backup once`() {
        val (id, current) = account("factor-admin", true)
        val password = "old-password-123"
        val setup = auth.setupFactor(current, com.melltok.dto.FactorRequest(password))
        val another = "Bearer ${auth.login("factor-admin", password).token}"
        val generator = dev.samstevens.totp.code.DefaultCodeGenerator()
        val period = Instant.now().epochSecond / 30
        val code = generator.generate(setup.secret, period)
        assertThrows(ValidationException::class.java) { auth.confirmFactor(another, code) }
        auth.confirmFactor(current, code)
        assertTrue(auth.listSessions(current).single().current)
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(another) }
        assertThrows(UnauthorizedException::class.java) { auth.login("factor-admin", password) }
        assertThrows(UnauthorizedException::class.java) { auth.login("factor-admin", password, code) }
        val next = generator.generate(setup.secret, period + 1)
        assertEquals(id, auth.login("factor-admin", password, next).id)
        assertThrows(UnauthorizedException::class.java) { auth.login("factor-admin", password, next) }
        val recovery = setup.codes.first()
        assertEquals(id, auth.login("factor-admin", password, recovery).id)
        assertThrows(UnauthorizedException::class.java) { auth.login("factor-admin", password, recovery) }
        val stored = users.findById(id).orElseThrow()
        assertNotEquals(setup.secret, stored.mfaSecret)
        assertFalse(stored.mfaRecovery!!.contains(setup.codes.last()))
    }

    @Test
    fun `ordinary user can enable replace and disable factor with proof`() {
        val (id, current) = account("factor-user")
        val password = "old-password-123"
        val setup = auth.setupFactor(current, com.melltok.dto.FactorRequest(password))
        val code = dev.samstevens.totp.code.DefaultCodeGenerator().generate(setup.secret, Instant.now().epochSecond / 30)
        auth.confirmFactor(current, code)
        assertThrows(UnauthorizedException::class.java) { auth.login("factor-user", password) }
        val recoveryLogin = "Bearer ${auth.login("factor-user", password, setup.codes[0]).token}"
        assertThrows(ValidationException::class.java) {
            auth.disableFactor(current, com.melltok.dto.FactorRequest("incorrect", setup.codes[1]))
        }
        assertThrows(ValidationException::class.java) {
            auth.disableFactor(current, com.melltok.dto.FactorRequest(password, "000000"))
        }
        auth.disableFactor(current, com.melltok.dto.FactorRequest(password, setup.codes[1]))
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(recoveryLogin) }
        assertEquals(id, auth.login("factor-user", password).id)
        assertNull(users.findById(id).orElseThrow().mfaSecret)
        assertNull(users.findById(id).orElseThrow().mfaRecovery)
    }

    @Test
    fun `avatar privacy canonical format and deletion`() {
        val (id, token) = account("avatar-owner")
        val (_, other) = account("avatar-other")
        val original = java.awt.image.BufferedImage(320,180,java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val out = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(original,"png",out)
        val saved = auth.updateAvatar(token,out.toByteArray()).avatar!!
        assertTrue(saved.startsWith("data:image/jpeg;base64,"))
        val decoded = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(
            java.util.Base64.getDecoder().decode(saved.substringAfter(","))))
        assertEquals(256, decoded.width)
        assertEquals(256, decoded.height)
        assertEquals(saved, auth.avatar(token).avatar)
        assertNull(auth.avatar(other).avatar)
        assertThrows(ValidationException::class.java) { auth.updateAvatar(token,"not-image".toByteArray()) }
        assertEquals(saved, auth.avatar(token).avatar)
        auth.removeAvatar(token)
        assertNull(auth.avatar(token).avatar)
        auth.updateAvatar(token,out.toByteArray())
        auth.deleteOwnAccount(token)
        assertFalse(users.existsById(id))
    }

    @Test
    fun `closing other sessions keeps current login and unrelated accounts`() {
        val (_, current) = account("active-owner")
        val (_, separate) = account("separate")
        val old = "Bearer ${auth.login("active-owner", "old-password-123").token}"
        repeat(2) {
            mvc.delete("/api/auth/sessions") { header("Authorization", current) }
                .andExpect { status { isNoContent() } }
        }
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(old) }
        assertTrue(auth.listSessions(current).single().current)
        assertEquals(2, auth.listSessions(separate).size)
    }

    @Test
    fun `new sessions follow role lifetime and cookie matches server expiry`() {
        val registration = auth.register("long-session", "old-password-123")
        val userToken = "Bearer ${registration.token}"
        assertLifetime(userToken, 2_592_000L)
        val renewed = auth.changePassword(userToken, "old-password-123", "new-password-123")
        assertLifetime("Bearer ${renewed.token}", 2_592_000L)
        val (_, adminToken) = account("ttl-admin", true)
        assertLifetime(adminToken, 86_400L)

        auth.updateUserRole(adminToken, registration.id, "ADMIN")
        assertThrows(UnauthorizedException::class.java) { auth.requireUser("Bearer ${renewed.token}") }
        val login = mvc.post("/api/auth/login") {
            header("X-MellTok-Request", "1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"username":"long-session","password":"new-password-123"}"""
        }.andExpect { status { isOk() } }.andReturn().response
        val cookie = login.getHeader("Set-Cookie")!!
        val jwt = cookie.substringAfter("melltok_session=").substringBefore(";")
        val maxAge = Regex("Max-Age=(\\d+)").find(cookie)!!.groupValues[1].toLong()
        assertTrue(maxAge in 86_397L..86_400L)
        assertTrue(cookie.contains("HttpOnly"))
        assertLifetime("Bearer $jwt", 86_400L)
    }

    private fun assertLifetime(token: String, seconds: Long) {
        val current = auth.listSessions(token).single { it.current }
        val row = sessions.findById(UUID.fromString(current.id)).orElseThrow()
        assertEquals(seconds, row.expiresAt.epochSecond - row.createdAt.epochSecond)
        assertEquals(row.expiresAt.epochSecond, auth.currentUser(token).expiresAt)
        val jwtPayload = Base64.getUrlDecoder().decode(token.removePrefix("Bearer ").split(".")[1])
        val claims = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(jwtPayload)
        assertEquals(row.expiresAt.epochSecond, claims["exp"].asLong())
    }

    @Test
    fun `expired last session leaves account and preferences available on next login`() {
        val registered = auth.register("persistent-account", "old-password-123")
        val token = "Bearer ${registered.token}"
        auth.onboarding(token, listOf("Music", "Sport", "Games"))
        val row = sessions.findById(UUID.fromString(auth.listSessions(token).single().id)).orElseThrow()
        row.createdAt = Instant.now().minusSeconds(10)
        row.expiresAt = Instant.now().minusSeconds(1)
        sessions.saveAndFlush(row)
        auth.expireSessions()
        assertFalse(sessions.existsById(row.id!!))
        assertTrue(users.existsById(registered.id))
        assertTrue(preferences.findAllByUserIdOrderByScoreDesc(registered.id).isNotEmpty())
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(token) }
        val login = auth.login("persistent-account", "old-password-123")
        assertEquals(registered.id, login.id)
        assertLifetime("Bearer ${login.token}", 2_592_000L)
    }

    @Test
    fun `server expiry wins over JWT expiry and cleanup removes only expired sessions`() {
        val one = "Bearer ${auth.register("expiry-owner", "old-password-123").token}"
        val two = "Bearer ${auth.login("expiry-owner", "old-password-123").token}"
        val id = UUID.fromString(auth.listSessions(one).single { it.current }.id)
        val row = sessions.findById(id).orElseThrow()
        row.createdAt = Instant.now().minusSeconds(10)
        row.expiresAt = Instant.now().minusSeconds(1)
        sessions.saveAndFlush(row)
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(one) }
        assertTrue(auth.listSessions(two).single().current)
        auth.expireSessions()
        assertFalse(sessions.existsById(id))
        assertDoesNotThrow { auth.requireUser(two) }
    }

    @Test
    fun `a concurrent password change invalidates every session issued with the previous password`() {
        val first = "Bearer ${auth.register("login-race", "old-password-123").token}"
        var oldLogin: String? = null
        var newLogin: String? = null
        val outcomes = concurrently(
            { oldLogin = auth.login("login-race", "old-password-123").token },
            { newLogin = auth.changePassword(first, "old-password-123", "new-password-123").token }
        )
        assertNull(outcomes[1])
        assertTrue(outcomes[0] == null || outcomes[0] is UnauthorizedException)
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(first) }
        oldLogin?.let { token -> assertThrows(UnauthorizedException::class.java) { auth.requireUser("Bearer $token") } }
        assertTrue(auth.listSessions("Bearer $newLogin").single().current)
    }

    @Test
    fun `role changes require fresh login on every device and leave other accounts alone`() {
        val (_, admin) = account("role-owner", true)
        val (id, first) = account("role-target")
        assertThrows(com.melltok.exception.ForbiddenException::class.java) { auth.accountAudit(first) }
        val second = "Bearer ${auth.login("role-target", "old-password-123").token}"
        auth.updateUserRole(admin, id, "USER")
        assertEquals(id, auth.requireUser(first).id)
        auth.updateUserRole(admin, id, "ADMIN")
        for (old in listOf(first, second)) {
            assertThrows(UnauthorizedException::class.java) { auth.requireUser(old) }
        }
        val promoted = "Bearer ${auth.login("role-target", "old-password-123").token}"
        assertEquals(id, auth.requireAdmin(promoted).id)
        auth.updateUserRole(admin, id, "USER")
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(promoted) }
        assertTrue(sessions.findByAccountIdAndExpiresAtAfterOrderByCreatedAtDesc(id, Instant.now()).isEmpty())
        assertEquals("role-owner", auth.requireAdmin(admin).username)
        val events = auth.accountAudit(admin).filter { it.targetId == id }
        assertEquals(listOf("ROLE_USER", "ROLE_ADMIN"), events.map { it.action.name })
        assertTrue(events.all { it.actorId == auth.requireAdmin(admin).id })
    }

    @Test
    fun `private API calls reject conflicting identities and disable caching`() {
        val (_, first) = account("header-first")
        val (_, second) = account("cookie-second")
        mvc.get("/api/videos/favorites") {
            header("Authorization", first)
            cookie(Cookie("melltok_session", second.removePrefix("Bearer ")))
        }.andExpect {
            status { isUnauthorized() }
            header { string("Cache-Control", "no-store") }
        }
        mvc.get("/api/videos/favorites") {
            header("Authorization", first)
        }.andExpect {
            status { isOk() }
            header { string("Cache-Control", "no-store") }
        }
    }

    @Test
    fun `manual upload authorizes before resolving the required file part`() {
        val (_, ordinary) = account("upload-member")
        mvc.post("/api/admin/videos/upload") {
            contentType = MediaType.MULTIPART_FORM_DATA
        }.andExpect { status { isUnauthorized() } }
        mvc.post("/api/admin/videos/upload") {
            header("Authorization", ordinary)
            contentType = MediaType.MULTIPART_FORM_DATA
        }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `last admin cannot be demoted and a second admin allows normal changes`() {
        val (first, token) = account("first-admin", true)
        assertThrows(ConflictException::class.java) { auth.updateUserRole(token, first, "USER") }
        assertThrows(ConflictException::class.java) { auth.deleteUser(token, first) }
        assertEquals("ADMIN", auth.updateUserRole(token, first, "ADMIN").role)
        val (second, _) = account("second-admin")
        auth.updateUserRole(token, second, "ADMIN")
        assertEquals("USER", auth.updateUserRole(token, second, "USER").role)
        auth.updateUserRole(token, second, "ADMIN")
        auth.deleteUser(token, second)
        assertFalse(users.existsById(second))
        assertEquals(1L, users.countByRole(UserRole.ADMIN))
    }

    @Test
    fun `user can delete own account through API and token is revoked`() {
        val (id, token) = account("self-delete")
        val (otherId, otherToken) = account("keep-other")
        auth.onboarding(token, listOf("Music", "Sport", "Games"))
        assertFalse(preferences.findAllByUserIdOrderByScoreDesc(id).isEmpty())
        mvc.delete("/api/auth/me").andExpect { status { isUnauthorized() } }
        mvc.delete("/api/auth/me") {
            header("Authorization", token)
        }.andExpect { status { isNoContent() } }
        assertFalse(users.existsById(id))
        assertTrue(preferences.findAllByUserIdOrderByScoreDesc(id).isEmpty())
        assertThrows(UnauthorizedException::class.java) { auth.requireUser(token) }
        assertEquals(otherId, auth.requireUser(otherToken).id)
    }

    @Test
    fun `last administrator cannot delete own account through API`() {
        val (id, token) = account("last-self-admin", true)
        mvc.delete("/api/auth/me") {
            header("Authorization", token)
        }.andExpect { status { isConflict() } }
        assertTrue(users.existsById(id))
    }

    @Test
    fun `admin can delete self through admin endpoint when another admin remains`() {
        val (id, token) = account("self-admin", true)
        account("remaining-admin", true)
        auth.deleteUser(token, id)
        assertFalse(users.existsById(id))
        assertEquals(1L, users.countByRole(UserRole.ADMIN))
    }

    @Test
    fun `concurrent self deletions preserve the last administrator`() {
        val (_, firstToken) = account("self-race-first", true)
        val (_, secondToken) = account("self-race-second", true)
        val outcomes = concurrently(
            { auth.deleteOwnAccount(firstToken) },
            { auth.deleteOwnAccount(secondToken) }
        )
        assertEquals(1, outcomes.count { it == null })
        assertEquals(1, outcomes.count { it is ConflictException })
        assertEquals(1L, users.countByRole(UserRole.ADMIN))
    }

    private fun concurrently(vararg actions: () -> Unit): List<Throwable?> {
        val pool = Executors.newFixedThreadPool(actions.size)
        val ready = CountDownLatch(actions.size)
        val start = CountDownLatch(1)
        try {
            val futures = actions.map { action -> pool.submit<Throwable?> {
                ready.countDown()
                check(start.await(10, TimeUnit.SECONDS))
                runCatching(action).exceptionOrNull()
            } }
            check(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            start.countDown()
            pool.shutdownNow()
            pool.awaitTermination(10, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `concurrent self demotions leave one administrator`() {
        val (first, firstToken) = account("race-first", true)
        val (second, secondToken) = account("race-second", true)
        val outcomes = concurrently(
            { auth.updateUserRole(firstToken, first, "USER") },
            { auth.updateUserRole(secondToken, second, "USER") }
        )
        assertEquals(1, outcomes.count { it == null })
        assertEquals(1, outcomes.count { it is ConflictException })
        assertEquals(1L, users.countByRole(UserRole.ADMIN))
    }

    @Test
    fun `concurrent cross deletions recheck whether the acting admin still exists`() {
        val (first, firstToken) = account("delete-first", true)
        val (second, secondToken) = account("delete-second", true)
        val outcomes = concurrently(
            { auth.deleteUser(firstToken, second) },
            { auth.deleteUser(secondToken, first) }
        )
        assertEquals(1, outcomes.count { it == null })
        assertEquals(1, outcomes.count { it is UnauthorizedException })
        assertEquals(1L, users.countByRole(UserRole.ADMIN))
    }

    @Test
    fun `concurrent password changes accept only one old credential`() {
        val (id, token) = account("password-race")
        val outcomes = concurrently(
            { auth.changePassword(token, "old-password-123", "new-password-one") },
            { auth.changePassword(token, "old-password-123", "new-password-two") }
        )
        assertEquals(1, outcomes.count { it == null })
        assertEquals(1, outcomes.count { it is UnauthorizedException })
        assertEquals(1L, users.findById(id).orElseThrow().tokenVersion)
    }
}
