package com.melltok.service

import com.melltok.exception.NotFoundException
import com.melltok.model.*
import com.melltok.repository.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@Transactional
class PersonalLibraryTest @Autowired constructor(
    private val library: PersonalLibrary, private val users: UserRepository,
    private val videos: VideoRepository, private val preferences: PreferenceService
) {
    private fun user(name: String) = users.save(User(username = name, passwordHash = "unused"))

    @Test
    fun `collections are private and cursor survives item removal`() {
        val owner = user("collector")
        val other = user("another")
        val ids = videos.saveAll((1..22).map { Video() }).map { it.id!! }
        val id = library.save(owner, null, " Watch later ", ids.first())
        ids.forEach { library.membership(owner, id, it, true) }
        assertEquals(22L, library.list(owner, ids.first()).single().count)
        assertTrue(library.list(owner, ids.first()).single().included)
        assertTrue(library.list(other, null).isEmpty())
        val first = library.page(owner, id, null)
        assertEquals(ids.reversed().take(20), first.items.map { it.id })
        library.membership(owner, id, ids.last(), false)
        assertEquals(ids.take(2).reversed(), library.page(owner, id, first.nextCursor).items.map { it.id })
        library.save(owner, id, "Films", null)
        assertEquals("Films", library.list(owner, null).single().name)
        assertThrows(NotFoundException::class.java) { library.page(other, id, null) }
        assertThrows(NotFoundException::class.java) { library.membership(other, id, ids.first(), false) }
        assertThrows(NotFoundException::class.java) { library.remove(other, id) }
        library.remove(owner, id)
        assertTrue(library.list(owner, null).isEmpty())
        assertTrue(videos.existsById(ids.first()))
    }

    @Test
    fun `replacing interests is idempotent and preserves learned weights`() {
        val viewer = user("interests")
        val key = PreferenceType.CATEGORY to "cats"
        preferences.like(viewer, Video(category = "cats"))
        repeat(2) { library.interests(viewer, listOf("Cats", " cats ")) }
        assertEquals(listOf("cats"), library.interests(viewer))
        assertTrue(preferences.recommendationWeights(viewer.id, emptyList()).getValue(key) in 8.9..9.0)
        library.interests(viewer, emptyList())
        assertTrue(preferences.recommendationWeights(viewer.id, emptyList()).getValue(key) in 2.9..3.0)
    }
}
