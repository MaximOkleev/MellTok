package com.melltok.service

import com.melltok.model.*
import com.melltok.repository.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@Transactional
class LikeIntegrationTest @Autowired constructor(
    private val videoInteraction: VideoInteractionService,
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val likes: VideoLikeRepository,
    private val preferences: UserPreferenceRepository
) {
    @Test
    fun `like can be removed and added again without removing another users like`() {
        val user = users.save(User(username = "like-owner", passwordHash = "unused"))
        val other = users.save(User(username = "like-other", passwordHash = "unused"))
        val video = videos.saveAndFlush(Video(category = "test-category", tags = "test-tag", likes = 1))
        val id = video.id!!
        likes.save(VideoLike(userId = other.id, videoId = id))
        val added = videoInteraction.like(id, user)
        assertTrue(added.likedByMe)
        assertEquals(2L, added.likes)
        val removed = videoInteraction.like(id, user)
        assertFalse(removed.likedByMe)
        assertEquals(1L, removed.likes)
        assertFalse(likes.existsByUserIdAndVideoId(user.id, id))
        assertTrue(likes.existsByUserIdAndVideoId(other.id, id))
        assertEquals(0, preferences.findByUserIdAndTypeAndValueIgnoreCase(user.id, PreferenceType.CATEGORY, "test-category")!!.score)
        assertEquals(0, preferences.findByUserIdAndTypeAndValueIgnoreCase(user.id, PreferenceType.TAG, "test-tag")!!.score)
        val restored = videoInteraction.like(id, user)
        assertTrue(restored.likedByMe)
        assertEquals(2L, restored.likes)
    }
}
