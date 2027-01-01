package com.melltok.controller

import com.melltok.dto.CreateInvitationRequest
import com.melltok.exception.ForbiddenException
import com.melltok.exception.ConflictException
import com.melltok.model.User
import com.melltok.model.UserRole
import com.melltok.model.Video
import com.melltok.repository.*
import com.melltok.service.*
import jakarta.servlet.http.Cookie
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.head
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["app.closed-access=true"])
@AutoConfigureMockMvc
class ClosedAccessIntegrationTest @Autowired constructor(
    private val mvc: MockMvc, private val json: ObjectMapper, private val auth: AuthService,
    private val users: UserRepository, private val videos: VideoRepository, private val files: VideoFileService,
    private val invites: InvitationRepository, private val invitationService: InvitationService,
    private val sessions: UserSessionRepository, private val tx: TransactionTemplate,
    private val grants: AdminMediaGrantService
) {
    companion object {
        @JvmStatic @DynamicPropertySource
        fun datasource(registry: DynamicPropertyRegistry) {
            if (System.getenv("MELLTOK_DISPOSABLE_POSTGRES") != "true") {
                registry.add("spring.datasource.url") { "jdbc:h2:mem:closed-access;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE" }
            }
        }
    }
    private val createdFiles = mutableListOf<Path>()
    @AfterEach fun cleanup() = createdFiles.forEach(Files::deleteIfExists)
    private fun createUser(role: UserRole = UserRole.USER): User = users.saveAndFlush(User(
        username = "closed-${UUID.randomUUID()}", passwordHash = BCryptPasswordEncoder(10).encode("strong-pass-1")!!, role = role))
    private fun file(ext: String): String = files.baseDir.resolve("closed-${UUID.randomUUID()}.$ext").let {
        Files.write(it, "0123456789".toByteArray()); createdFiles.add(it); it.fileName.toString()
    }
    private fun token(user: User) = auth.login(user.username, "strong-pass-1").token

    @Test @Transactional
    fun `closed catalog and every media route require a valid session even for HEAD and Range`() {
        val user = createUser()
        val token = token(user)
        val video = videos.saveAndFlush(Video(storedFileName=file("mp4"), previewFileName=file("jpg"), thumbnailSheetFileName=file("jpg")))
        val id = video.id!!
        for (path in listOf("/api/videos/feed", "/api/videos/popular", "/api/videos/latest", "/api/videos/search?q=clip",
            "/api/videos/category?category=test", "/api/videos/tag?tag=test", "/api/videos/$id",
            "/api/videos/$id/file", "/api/videos/$id/preview", "/api/videos/$id/thumbnail-sheet", "/api/me/collections")) {
            mvc.get(path).andExpect { status { isUnauthorized() }; header { string(HttpHeaders.CACHE_CONTROL, containsString("no-store")) } }
        }
        mvc.post("/api/videos/recommended/page").andExpect { status { isUnauthorized() } }
        mvc.head("/api/videos/$id/file").andExpect { status { isUnauthorized() } }
        mvc.get("/api/videos/$id/file") { header(HttpHeaders.RANGE, "bytes=0-3") }.andExpect { status { isUnauthorized() } }
        mvc.get("/api/auth/access-mode").andExpect { status { isOk() }; jsonPath("$.closedAccess") { value(true) }; jsonPath("$.offlineAllowed") { value(false) } }
        for (path in listOf("/api/videos/$id", "/api/videos/$id/preview", "/api/videos/$id/thumbnail-sheet")) {
            mvc.get(path) { cookie(Cookie("melltok_session", token)) }.andExpect { status { isOk() }; header { string(HttpHeaders.CACHE_CONTROL, containsString("no-store")) } }
        }
        mvc.get("/api/videos/$id/file") { cookie(Cookie("melltok_session", token)); header(HttpHeaders.RANGE,"bytes=2-5") }.andExpect {
            status { isPartialContent() }; content { bytes("2345".toByteArray()) }; header { string(HttpHeaders.CACHE_CONTROL, containsString("private")) }
        }
        mvc.head("/api/videos/$id/file") { cookie(Cookie("melltok_session", token)) }.andExpect { status { isOk() } }
        auth.logout("Bearer $token")
        mvc.get("/api/videos/$id/preview") { cookie(Cookie("melltok_session", token)); header(HttpHeaders.IF_NONE_MATCH,"*") }.andExpect { status { isUnauthorized() } }
    }

    @Test @Transactional
    fun `admin invitation returned once ordinary user cannot manage invitations and admin media grant binds session`() {
        val admin = createUser(UserRole.ADMIN)
        val administrator = token(admin)
        val user = token(createUser())
        mvc.get("/api/admin/invitations") { header(HttpHeaders.AUTHORIZATION,"Bearer $user") }.andExpect { status { isForbidden() } }
        val created = mvc.post("/api/admin/invitations") {
            header(HttpHeaders.AUTHORIZATION,"Bearer $administrator")
            contentType=MediaType.APPLICATION_JSON; content="""{"validHours":24,"maxUses":1}"""
        }.andExpect { status { isOk() }; jsonPath("$.code") { exists() } }.andReturn().response.contentAsString
        val result = json.readTree(created)
        val code = result["code"].asText()
        assertEquals(43,code.length)
        val id = result["invitation"]["id"].asLong()
        val listing = mvc.get("/api/admin/invitations") { header(HttpHeaders.AUTHORIZATION,"Bearer $administrator") }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        assertFalse(listing.contains(code));assertFalse(listing.contains("codeHash"))
        mvc.post("/api/auth/register") {
            header("X-MellTok-Request","1"); contentType=MediaType.APPLICATION_JSON
            content="""{"username":"closed-registration","password":"strong-pass-2","invitation":"$code"}"""
        }.andExpect { status { isOk() }; header { exists(HttpHeaders.SET_COOKIE) }; jsonPath("$.role") { value("USER") } }
        assertEquals(1,invites.findById(id).orElseThrow().usedCount)
        // Admin media capability alone isn't a closed-mode session, and can't be shared with another admin.
        val video = videos.saveAndFlush(Video(storedFileName=file("mp4")))
        val grant = grants.issue(video.id!!, auth.requireAdminSession("Bearer $administrator").id)
        val media = "/api/admin/media/${video.id}/file?grant=$grant"
        mvc.get(media).andExpect { status { isUnauthorized() } }
        mvc.get(media) { header(HttpHeaders.AUTHORIZATION,"Bearer $user") }.andExpect { status { isForbidden() } }
        val other = token(createUser(UserRole.ADMIN))
        mvc.get(media) { header(HttpHeaders.AUTHORIZATION,"Bearer $other") }.andExpect { status { isUnauthorized() } }
        mvc.get(media) { cookie(Cookie("melltok_session",administrator)) }.andExpect { status { isOk() } }
    }

    @Test
    fun `expired revoked missing and reused invitations fail and failed registration rolls back use`() {
        val actor = 123L
        val created = invitationService.create(actor,CreateInvitationRequest())
        val expired = invitationService.create(actor,CreateInvitationRequest())
        val revoked = invitationService.create(actor,CreateInvitationRequest())
        val name = "closed-${UUID.randomUUID()}"
        val duplicate = createUser()
        try {
            tx.executeWithoutResult { val row=invites.findById(expired.invitation.id).orElseThrow();row.createdAt=Instant.now().minusSeconds(7200);row.expiresAt=Instant.now().minusSeconds(10) }
            invitationService.revoke(revoked.invitation.id,actor)
            for (bad in listOf(null,"not-valid",expired.code,revoked.code)) {
                assertThrows(ForbiddenException::class.java) { auth.register(name,"strong-pass-2",bad) }
            }
            assertThrows(ConflictException::class.java) { auth.register(duplicate.username,"strong-pass-2",created.code) }
            assertEquals(0,invites.findById(created.invitation.id).orElseThrow().usedCount)
            auth.register(name,"strong-pass-2",created.code)
            assertThrows(ForbiddenException::class.java) { auth.register(name+"-2","strong-pass-2",created.code) }
        } finally {
            tx.executeWithoutResult {
                listOfNotNull(users.findByUsername(name),users.findByUsername(duplicate.username)).forEach { sessions.revokeAll(it.id);users.delete(it) }
                listOf(created,expired,revoked).forEach { invites.deleteById(it.invitation.id) }
            }
        }
    }

    @Test
    fun `registration returns distinct codes only after invitation validation`() {
        val existing = createUser()
        val invite = invitationService.create(123, CreateInvitationRequest())
        try {
            for ((code, status, expected) in listOf(
                Triple("invalid", 403, "INVITATION_INVALID"),
                Triple(invite.code, 409, "USERNAME_TAKEN")
            )) {
                mvc.post("/api/auth/register") {
                    header("X-MellTok-Request", "1")
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"username":"${existing.username}","password":"strong-pass-2","invitation":"$code"}"""
                }.andExpect { status { isEqualTo(status) }; jsonPath("$.code") { value(expected) } }
            }
            assertEquals(0, invites.findById(invite.invitation.id).orElseThrow().usedCount)
        } finally {
            tx.executeWithoutResult { users.delete(existing); invites.deleteById(invite.invitation.id) }
        }
    }

    @Test
    fun `same username concurrent registrations consume only winning invitation`() {
        val name = "closed-${UUID.randomUUID()}"
        val codes = List(2) { invitationService.create(123, CreateInvitationRequest()) }
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val results = codes.map { invite -> pool.submit<Boolean> {
                start.await()
                try { auth.register(name, "strong-pass-2", invite.code); true }
                catch (_: com.melltok.exception.UsernameTakenException) { false }
            } }
            start.countDown()
            assertEquals(1, results.count { it.get(15, TimeUnit.SECONDS) })
            assertEquals(1, codes.sumOf { invites.findById(it.invitation.id).orElseThrow().usedCount })
        } finally {
            pool.shutdownNow()
            tx.executeWithoutResult {
                users.findByUsername(name)?.let { sessions.revokeAll(it.id); users.delete(it) }
                codes.forEach { invites.deleteById(it.invitation.id) }
            }
        }
    }

    @Test
    fun `concurrent registrations cannot both consume an invitation`() {
        val created = invitationService.create(123, CreateInvitationRequest())
        val names = List(2) { "closed-${UUID.randomUUID()}" }
        val pool=Executors.newFixedThreadPool(2)
        val start=CountDownLatch(1)
        try {
            val results=names.map { name -> pool.submit<Boolean> {
                start.await()
                try { auth.register(name,"strong-pass-2",created.code);true }
                catch (_: ForbiddenException) { false }
            } }
            start.countDown()
            assertEquals(1,results.count { it.get(15,TimeUnit.SECONDS) })
            assertEquals(1,invites.findById(created.invitation.id).orElseThrow().usedCount)
        } finally {
            pool.shutdownNow()
            tx.executeWithoutResult {
                names.mapNotNull(users::findByUsername).forEach { sessions.revokeAll(it.id);users.delete(it) }
                invites.deleteById(created.invitation.id)
            }
        }
    }
}
