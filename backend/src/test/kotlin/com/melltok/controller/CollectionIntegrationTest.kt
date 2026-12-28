package com.melltok.controller

import com.melltok.exception.ConflictException
import com.melltok.exception.NotFoundException
import com.melltok.exception.ValidationException
import com.melltok.model.AdminGuard
import com.melltok.model.HiddenVideo
import com.melltok.model.Video
import com.melltok.model.VideoCollection
import com.melltok.model.VideoReport
import com.melltok.model.VideoStatus
import com.melltok.repository.*
import com.melltok.service.AuthService
import com.melltok.service.PersonalLibrary
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CollectionIntegrationTest @Autowired constructor(
    private val mvc: MockMvc,
    private val auth: AuthService,
    private val library: PersonalLibrary,
    private val videos: VideoRepository,
    private val collections: CollectionRepository,
    private val items: CollectionItemRepository,
    private val hidden: HiddenVideoRepository,
    private val reports: VideoReportRepository,
    private val guard: AdminGuardRepository,
    private val em: EntityManager
) {
    private val root = "/api/me/collections"
    private fun register(name: String) = "Bearer ${auth.register(name, "collection-test-123").token}"
    private fun video() = requireNotNull(videos.save(Video()).id)

    @Test
    fun `watch later and order survive login and are erased with the account`() {
        guard.saveAndFlush(AdminGuard()) // H2 tests run without the V8 seed migration.
        val token = register("later-user")
        val first = video()
        val second = video()
        fun save(id: Long) = mvc.put("$root/watch-later/videos/$id") {
            header("Authorization", token)
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString.toLong()
        val list = save(first)
        assertEquals(list, save(second))
        assertEquals(list, save(first))
        mvc.put("$root/$list/videos/$first/order") {
            header("Authorization", token)
            contentType = MediaType.APPLICATION_JSON
            content = """{"direction":"up"}"""
        }.andExpect { status { isNoContent() } }
        mvc.put("$root/$list/videos/$second/resume") {
            header("Authorization", token)
        }.andExpect { status { isNoContent() } }

        auth.logout(token)
        em.flush()
        em.clear()
        val next = "Bearer ${auth.login("later-user", "collection-test-123").token}"
        mvc.get("$root?videoId=$second") { header("Authorization", next) }.andExpect {
            status { isOk() }
            jsonPath("$[0].watchLater") { value(true) }
            jsonPath("$[0].count") { value(2) }
            jsonPath("$[0].included") { value(true) }
            jsonPath("$[0].resumeVideoId") { value(second.toInt()) }
        }
        mvc.get("$root/$list") { header("Authorization", next) }.andExpect {
            status { isOk() }
            jsonPath("$.items[0].id") { value(first.toInt()) }
        }
        mvc.get("$root/$list?resume=true") { header("Authorization", next) }.andExpect {
            status { isOk() }
            jsonPath("$.items[0].id") { value(second.toInt()) }
        }
        val target = library.save(auth.requireUser(next), null, "Films", null)
        mvc.post("$root/$list/videos/$second/move") {
            header("Authorization", next)
            contentType = MediaType.APPLICATION_JSON
            content = """{"targetCollectionId":$target}"""
        }.andExpect { status { isNoContent() } }
        assertFalse(items.existsByCollectionIdAndVideoId(list, second))
        assertTrue(items.existsByCollectionIdAndVideoId(target, second))
        auth.deleteOwnAccount(next)
        em.flush()
        em.clear()
        assertFalse(collections.existsById(list))
        assertFalse(collections.existsById(target))
        assertFalse(items.existsByCollectionIdAndVideoId(list, first))
        assertFalse(items.existsByCollectionIdAndVideoId(target, second))
        assertTrue(videos.existsById(first))
        val replacement = auth.requireUser(register("later-user"))
        assertTrue(library.list(replacement, null).isEmpty())
    }

    @Test
    fun `watch later name is reserved before the first quick save`() {
        val owner = auth.requireUser(register("collection-rename"))
        val clip = video()
        val id = library.save(owner, null, "Films", clip)
        val reserved = "  посмотреть   ПОЗЖЕ "
        assertThrows(ConflictException::class.java) {
            library.save(owner, null, reserved, clip)
        }
        assertThrows(ConflictException::class.java) {
            library.save(owner, id, reserved, null)
        }
        val saved = library.list(owner, clip).single()
        assertEquals("Films", saved.name)
        assertFalse(saved.watchLater)
        assertTrue(saved.included)
        assertNotEquals(id, library.watchLater(owner, clip))
    }

    @Test
    fun `old watch later is reused and operations cannot cross account boundaries`() {
        val owner = auth.requireUser(register("collection-owner"))
        val other = auth.requireUser(register("collection-guest"))
        val video = video()
        val name = "посмотреть ПОЗЖЕ"
        val id = collections.save(VideoCollection(account = owner, name = name, nameKey = name.lowercase())).id
        library.membership(owner, id, video, true)
        assertEquals(id, library.watchLater(owner, video))
        assertTrue(library.list(owner, video).single().watchLater)
        val target = library.watchLater(other, video)
        assertNotEquals(id, target)
        assertThrows(NotFoundException::class.java) { library.move(owner, id, video, target) }
        assertThrows(NotFoundException::class.java) { library.move(other, id, video, target) }
        assertThrows(NotFoundException::class.java) { library.reorder(other, id, video, "up") }
        assertThrows(NotFoundException::class.java) { library.resume(other, id, video) }
        assertThrows(ValidationException::class.java) { library.move(owner, id, video, id) }
        assertThrows(ValidationException::class.java) { library.save(owner, id, "Other", null) }
        assertThrows(ValidationException::class.java) { library.remove(owner, id) }
        assertTrue(items.existsByCollectionIdAndVideoId(id, video))
        assertTrue(items.existsByCollectionIdAndVideoId(target, video))
    }

    @Test
    fun `swaps cross page boundaries and moving into an existing entry does not duplicate it`() {
        val owner = auth.requireUser(register("collection-pages"))
        val id = library.save(owner, null, "List", null)
        val ids = List(23) { video().also { library.membership(owner, id, it, true) } }.reversed()
        library.resume(owner, id, ids.first())
        library.resume(owner, id, ids[21])
        assertEquals(ids.drop(21), library.page(owner, id, null, true).items.map { it.id })
        library.reorder(owner, id, ids[19], "down")
        val first = library.page(owner, id, null)
        assertEquals(ids.take(19) + ids[20], first.items.map { it.id })
        val second = library.page(owner, id, first.nextCursor)
        assertEquals(listOf(ids[19]) + ids.drop(21), second.items.map { it.id })
        assertNull(second.nextCursor)
        val target = library.save(owner, null, "Second", ids[21])
        library.move(owner, id, ids[21], target)
        assertEquals(listOf(ids[21]), library.page(owner, target, null).items.map { it.id })
        assertNull(library.page(owner, id, null).resumeVideoId)
        assertFalse(items.existsByCollectionIdAndVideoId(id, ids[21]))
    }

    @Test
    fun `hidden reported and blocked videos are skipped by ordering and resume`() {
        val owner = auth.requireUser(register("visible-list"))
        val id = library.save(owner, null, "List", null)
        val ids = List(5) { video().also { library.membership(owner, id, it, true) } }
        library.resume(owner, id, ids[1])
        hidden.save(HiddenVideo(userId = owner.id, videoId = ids[1]))
        reports.save(VideoReport(userId = owner.id, videoId = ids[2], reason = "report"))
        videos.findById(ids[3]).get().status = VideoStatus.QUARANTINED
        library.reorder(owner, id, ids.first(), "up")
        val page = library.page(owner, id, null, true)
        assertEquals(listOf(ids.first(), ids.last()), page.items.map { it.id })
        assertNull(page.resumeVideoId)
        val summary = library.list(owner, ids[1]).single()
        assertNull(summary.resumeVideoId)
        assertFalse(summary.included)
        assertEquals(2L, summary.count)
        assertThrows(NotFoundException::class.java) { library.resume(owner, id, ids[2]) }
        assertThrows(NotFoundException::class.java) { library.reorder(owner, id, ids[3], "down") }
    }
}
