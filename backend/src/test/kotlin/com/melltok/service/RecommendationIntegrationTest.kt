package com.melltok.service

import com.melltok.dto.VideoProgressRequest
import com.melltok.model.*
import com.melltok.repository.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@Transactional
class RecommendationIntegrationTest @Autowired constructor(
    private val videoInteraction: VideoInteractionService,
    private val videoLibrary: VideoLibraryService,
    private val videoQuery: VideoQueryService,
    private val videoRecommendation: VideoRecommendationService,
    private val watchProgress: WatchProgressService,
    private val videos: VideoRepository,
    private val users: UserRepository,
    private val hidden: HiddenVideoRepository,
    private val reports: VideoReportRepository,
    private val views: VideoViewRepository,
    private val progress: VideoProgressRepository,
    private val favorites: VideoFavoriteRepository,
    private val impressions: VideoImpressionRepository,
    private val auth: AuthService,
    private val library: PersonalLibrary,
    private val storedPreferences: UserPreferenceRepository,
    private val preferences: PreferenceService
) {
    private fun user(name: String) = users.save(User(username = name, passwordHash = "unused"))

    @Test
    fun `offline transfer advances resume without replaying engagement or overwriting newer progress`() {
        val viewer = user("offline-merge")
        val id = videos.save(Video(durationSec = 120)).id!!
        for (sec in listOf(70, 5, 70)) {
            watchProgress.saveProgress(id, viewer, VideoProgressRequest(sec, offlineResume = true))
        }
        val row = progress.findByUserIdAndVideoId(viewer.id, id)!!
        assertEquals(70, row.positionSec)
        assertEquals(0, row.maxPositionSec)
        assertFalse(row.completed)
        assertTrue(library.learned(viewer).isEmpty())
    }

    @Test
    fun `reset keeps manual choices and library but forgets old reactions skips and topic penalties`() {
        val viewer = user("reset-profile")
        val other = user("unchanged-profile")
        val old = videos.save(Video(category = "Спорт", tags = "игры, матч")).id!!
        val suppressed = videos.save(Video(category = "Игры")).id!!
        val choice = videos.save(Video(category = "Игры")).id!!
        val similar = videos.save(Video(category = "Спорт", tags = "матч")).id!!
        library.interests(viewer, listOf("Игры"))
        videoInteraction.like(old, viewer)
        videoInteraction.favorite(old, viewer)
        views.save(VideoView(userId = viewer.id, videoId = old))
        videoInteraction.notInterested(suppressed, viewer)
        progress.save(VideoProgress(userId = viewer.id, videoId = choice, positionSec = 2,
            maxPositionSec = 2, quickExitPenalized = true))
        preferences.like(other, Video(category = "Спорт"))
        assertEquals(listOf("спорт", "матч"), library.learned(viewer))
        assertEquals(listOf("спорт"), library.learned(other))
        repeat(2) { assertEquals(listOf("игры"), library.resetLearnedInterests(viewer)) }
        assertTrue(library.learned(viewer).isEmpty())

        val rows = storedPreferences.findAllByUserIdOrderByScoreDesc(viewer.id)
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.selected && it.value == "игры" && it.score == 0 && it.decayPeriodDays == 21.0 })
        assertEquals(3, storedPreferences.findAllByUserIdOrderByScoreDesc(other.id).single().score)
        assertNull(other.preferencesResetAt)
        assertEquals(old, videoLibrary.favorites(1, viewer).single().id)
        val watched = videoLibrary.history(1, viewer).single()
        assertTrue(watched.id == old && watched.likedByMe && watched.favoriteByMe)
        assertNull(watched.recommendationReason)
        assertTrue(hidden.existsByUserIdAndVideoId(viewer.id, suppressed))
        assertEquals(2, progress.findByUserIdAndVideoId(viewer.id, choice)?.positionSec)
        val result = videoRecommendation.recommended(20, viewer)
        assertEquals(listOf(choice, similar), result.map { it.id })
        assertEquals(RecommendationReason.SELECTED.label, result.first().recommendationReason)
        assertEquals(RecommendationReason.POPULAR.label, result.last().recommendationReason)

        videoInteraction.like(old, viewer)
        videoInteraction.favorite(old, viewer)
        assertTrue(storedPreferences.findAllByUserIdOrderByScoreDesc(viewer.id).all { it.score == 0 })
        videoInteraction.like(old, viewer)
        assertEquals(3, storedPreferences.findByUserIdAndTypeAndValueIgnoreCase(
            viewer.id, PreferenceType.CATEGORY, "спорт")?.score)
        assertEquals(RecommendationReason.SIMILAR.label,
            videoRecommendation.recommendationPage(viewer, null, 0).items.last().recommendationReason)
    }

    @Test
    fun `onboarding then settings change opening topics despite dominant learned history`() {
        val name = "topic-switch"
        auth.register(name, "topic-switch-123")
        val token = "Bearer ${auth.login(name, "topic-switch-123").token}"
        val viewer = auth.requireUser(token)
        val games = videos.save(Video(category = "Игры", tags = "обзор"))
        val music = videos.save(Video(category = "Музыка", tags = "обзор"))
        videos.save(Video(category = "Животные"))
        val city = videos.save(Video(category = "Места"))
        val restricted = videos.save(Video(category = "Места", views = 10000))
        views.save(VideoView(userId = viewer.id, videoId = restricted.id!!))
        videos.saveAll((1..90).map { Video(category = "Спорт", views = 500) })
        storedPreferences.save(UserPreference(userId = viewer.id, type = PreferenceType.CATEGORY, value = "спорт", score = 99))
        auth.onboarding(token, listOf("Игры", "Музыка", "Еда"))
        fun firstPage() = videoRecommendation.recommendationPage(viewer, null, 0).items.map { it.id }
        val first = firstPage()
        assertEquals(20, first.distinct().size)
        assertEquals(setOf(games.id, music.id), first.take(2).toSet())
        assertFalse(restricted.id in first)
        assertEquals(listOf("места"), library.interests(viewer, listOf(" Путешествия ", "МЕСТА", "Другое")))
        repeat(2) { assertEquals(city.id, firstPage().first()) }
        assertEquals(city.id, videoRecommendation.recommended(1, viewer).single().id)
        assertTrue(preferences.recommendationWeights(viewer.id, emptyList()).getValue(PreferenceType.CATEGORY to "спорт") > 98)
    }

    @Test
    fun `legacy travel interests merge once while placeholder history stays neutral`() {
        val viewer = user("legacy-topics")
        for (value in listOf("путешествия", "места", "другое")) {
            storedPreferences.save(UserPreference(userId = viewer.id, type = PreferenceType.CATEGORY,
                value = value, score = 1, selected = true))
        }
        preferences.like(viewer, Video(category = "Другое", tags = "видео"))
        val profile = preferences.recommendationProfile(viewer.id, emptyList())
        assertEquals(setOf("места"), profile.selected)
        assertEquals(listOf("места"), library.interests(viewer))
        assertTrue(profile.weights.getValue(PreferenceType.CATEGORY to "места") in 7.9..8.0)
        assertTrue(profile.weights.keys.all { it.second == "места" })
        assertEquals("Места", MetadataNormalizer.category("путешествия", strict = true))
    }

    @Test
    fun `all eligible videos are reachable past 100 with idempotent retry and no phantom impressions`() {
        val viewer = user("long-session")
        val ids = videos.saveAll((1..127).map { Video(views = it.toLong()) }).map { it.id!! }.toSet()
        val previous = impressions.count()
        repeat(88) {
            val video = videos.save(Video(views = 2000L))
            views.save(VideoView(userId = viewer.id, videoId = video.id!!))
        }
        val restricted = videos.save(Video())
        hidden.save(HiddenVideo(userId = viewer.id, videoId = restricted.id!!))
        reports.save(VideoReport(userId = viewer.id, videoId = videos.save(Video()).id!!, reason = "test"))
        videos.save(Video(status = VideoStatus.QUARANTINED))
        videos.save(Video(processingStatus = VideoProcessingStatus.FAILED))
        var page = videoRecommendation.recommendationPage(viewer, null, 0)
        val seen = mutableSetOf<Long>()
        repeat(7) { index ->
            assertEquals(index, page.page)
            assertEquals(index < 6, page.hasMore)
            assertEquals(if (index < 6) 20 else 7, page.items.size)
            assertTrue(page.items.all { seen.add(it.id) })
            assertTrue(page.items.all { !it.recommendationReason.isNullOrBlank() })
            if (index == 2) {
                val replay = videoRecommendation.recommendationPage(viewer, page.sessionId, index)
                assertEquals(page.items.map { it.id to it.recommendationReason },
                    replay.items.map { it.id to it.recommendationReason })
            }
            if (page.hasMore) page = videoRecommendation.recommendationPage(viewer, page.sessionId, index + 1)
        }
        assertEquals(ids, seen)
        assertTrue(videoRecommendation.recommendationPage(viewer, page.sessionId, 7).items.isEmpty())
        assertEquals(previous, impressions.count())
        videoInteraction.recordImpression(ids.first(), viewer, "recommended")
        assertEquals(previous + 1, impressions.count())
    }

    @Test
    fun `undo preserves newer reactions and tag filtering matches whole tags`() {
        val viewer = user("restore-interests")
        val first = videos.save(Video(category = "Игры", tags = "кот"))
        val second = videos.save(Video(category = "Игры", tags = "лес, кот"))
        val other = videos.save(Video(tags = "котик"))
        videoInteraction.notInterested(first.id!!, viewer)
        videoInteraction.like(second.id!!, viewer)
        val page = videoRecommendation.recommendationPage(viewer, null, 0)
        // The unrelated tag wins. A soft dislike may still fill the last place.
        assertEquals(listOf(other.id, second.id), page.items.map { it.id })
        videoInteraction.undoNotInterested(first.id!!, viewer)
        val weights = preferences.recommendationWeights(viewer.id, hidden.findAllByUserId(viewer.id))
        assertTrue(weights.getValue(PreferenceType.CATEGORY to "игры") > 2.9)
        assertEquals(setOf(first.id, second.id), videoRecommendation.recommended(20, viewer, setOf(other.id!!)).map { it.id }.toSet())
    }

    @Test
    fun `latest cursor and second page use the same order and skip hidden rows before the limit`() {
        val viewer = user("latest-cursor")
        val first = videos.save(Video(createdAt = java.time.Instant.now().plusSeconds(120)))
        val next = videos.save(Video())
        repeat(8) {
            hidden.save(HiddenVideo(userId = viewer.id, videoId = videos.save(Video()).id!!))
        }
        val result = videoQuery.latest(1, viewer).single()
        assertEquals(next.id, result.id)
        assertEquals(first.id, videoQuery.latest(1, viewer, result.id).single().id)
    }

    @Test
    fun `library skips unavailable videos before limiting and seek alone never completes`() {
        val viewer = user("library-filter")
        val clip = videos.save(Video(durationSec = 120))
        fun save(video: Video) = favorites.save(VideoFavorite(userId = viewer.id, videoId = video.id!!))
        save(clip)
        save(videos.save(Video(status = VideoStatus.QUARANTINED)))
        save(videos.save(Video(processingStatus = VideoProcessingStatus.PROCESSING)))
        save(videos.save(Video(status = VideoStatus.HIDDEN)))
        assertEquals(clip.id, videoLibrary.favorites(1, viewer).single().id)
        assertFalse(watchProgress.saveProgress(clip.id!!, viewer, VideoProgressRequest(119, 120, 1.0)).completed)
        assertEquals(clip.id, videoLibrary.continueWatching(1, viewer).single().id)
        assertTrue(watchProgress.saveProgress(clip.id!!, viewer, VideoProgressRequest(119, 120, 115.0)).completed)
        assertTrue(videoLibrary.continueWatching(1, viewer).isEmpty())
    }

    @Test
    fun `library cursor survives ties and removal while filtering before limit`() {
        val viewer = user("library-cursor")
        val at = java.time.Instant.parse("2026-01-01T12:00:00.123456Z")
        val ids = (1..7).map { videos.save(Video()).id!! }
        ids.forEach { id ->
            favorites.save(VideoFavorite(userId = viewer.id, videoId = id, createdAt = at))
            views.save(VideoView(userId = viewer.id, videoId = id, createdAt = at))
            progress.save(VideoProgress(userId = viewer.id, videoId = id, lastOpenedAt = at, positionSec = 5))
        }
        hidden.save(HiddenVideo(userId = viewer.id, videoId = ids[6]))
        reports.save(VideoReport(userId = viewer.id, videoId = ids[5], reason = "skip"))
        for (section in listOf("favorites", "history", "continue")) {
            val first = videoLibrary.page(section, 2, null, viewer)
            assertEquals(ids.slice(3..4).reversed(), first.items.map { it.id })
            if (section == "favorites") favorites.delete(requireNotNull(favorites.findByUserIdAndVideoId(viewer.id, ids[3])))
            val second = videoLibrary.page(section, 2, requireNotNull(first.nextCursor), viewer)
            assertEquals(listOf(ids[2], ids[1]), second.items.map { it.id })
            val last = videoLibrary.page(section, 2, requireNotNull(second.nextCursor), viewer)
            assertEquals(ids.first(), last.items.single().id)
            assertNull(last.nextCursor)
        }
    }

    @Test
    fun `random and popular feeds fill past hidden rows and preserve rating weights`() {
        val viewer = user("rank-filter")
        val winner = videos.save(Video(shuffleKey = 0.0))
        val runnerUp = videos.save(Video(views = 4, shuffleKey = 0.0))
        favorites.save(VideoFavorite(userId = viewer.id, videoId = winner.id!!))
        repeat(10) {
            hidden.save(HiddenVideo(userId = viewer.id, videoId = videos.save(Video(views = 99)).id!!))
        }
        assertEquals(listOf(winner.id, runnerUp.id), videoQuery.popular(2, viewer).map { it.id })
        assertEquals(setOf(winner.id, runnerUp.id), videoQuery.feed(10, viewer).map { it.id }.toSet())
        assertEquals(winner.id, videos.topByFavorites(1).single().id)
    }

    @Test
    fun `a short start demotes only that clip and continued playback clears it`() {
        val viewer = user("short-start")
        val clip = videos.save(Video(category = "music", durationSec = 60, views = 1000))
        val other = videos.save(Video(category = "music", durationSec = 60))
        watchProgress.saveProgress(clip.id!!, viewer, VideoProgressRequest(2, 60, 2.0))
        assertTrue(progress.findByUserIdAndVideoId(viewer.id, clip.id!!)!!.quickExitPenalized)
        assertEquals(listOf(other.id, clip.id), videoRecommendation.recommended(2, viewer).map { it.id })
        watchProgress.saveProgress(clip.id!!, viewer, VideoProgressRequest(32, 60, 32.0))
        assertFalse(progress.findByUserIdAndVideoId(viewer.id, clip.id!!)!!.quickExitPenalized)
        assertTrue(preferences.recommendationWeights(viewer.id, emptyList()).getValue(PreferenceType.CATEGORY to "music") > 3.9)
    }

    @Test
    fun `a new reaction does not restore expired preferences`() {
        val viewer = user("old-interest")
        val clip = videos.save(Video(category = "old"))
        storedPreferences.save(UserPreference(userId = viewer.id, type = PreferenceType.CATEGORY, value = "old",
            score = 80, decayPeriodDays = 7.0, updatedAt = java.time.Instant.now().minusSeconds(86400L * 100)))
        videoInteraction.like(clip.id!!, viewer)
        val weight = preferences.recommendationWeights(viewer.id, emptyList()).getValue(PreferenceType.CATEGORY to "old")
        assertTrue(weight in 2.9..3.0)
    }

    @Test
    fun `likes of watched clips inform only the viewer's recommendations`() {
        val viewer = user("like-similarity")
        val seed = videos.save(Video(tags = "sky, clouds"))
        val related = videos.save(Video(tags = "Clouds, SKY"))
        val popular = videos.save(Video(views = 500))
        views.save(VideoView(userId = viewer.id, videoId = seed.id!!))
        videoInteraction.like(seed.id!!, viewer)
        assertEquals(related.id, videoRecommendation.recommended(1, viewer).single().id)
        assertEquals(popular.id, videoRecommendation.recommended(1, user("cold-user")).single().id)
    }

    @Test
    fun `hiding one unclassified video leaves a full page and undo restores eligibility`() {
        val viewer = user("generic-topics")
        val ids = videos.saveAll((1..25).map { Video(category = "Другое", tags = "видео") }).map { it.id!! }
        fun page() = videoRecommendation.recommendationPage(viewer, null, 0).items.map { it.id }
        val before = page()
        assertEquals(20, before.size)
        val target = before.first()
        videoInteraction.notInterested(target, viewer)
        val after = page()
        assertEquals(20, after.distinct().size)
        assertFalse(target in after)
        assertTrue(preferences.recommendationWeights(viewer.id, hidden.findAllByUserId(viewer.id)).values.none { it < 0 })
        videoInteraction.undoNotInterested(target, viewer)
        assertEquals(20, page().size)
        assertEquals(ids.toSet(), videoRecommendation.recommended(50, viewer).map { it.id }.toSet())
    }

    @Test
    fun `different selected tags surface first even when every genre is the same`() {
        val viewer = user("tag-priority")
        val sport = videos.save(Video(category = "Мемы", tags = "спорт, футбол"))
        val food = videos.save(Video(category = "Мемы", tags = "еда, обед"))
        repeat(30) { videos.save(Video(category = "Мемы", tags = "реакция", views = 100)) }
        preferences.seedOnboarding(viewer, listOf("Спорт", "Еда"))
        val pair = videoRecommendation.recommended(20, viewer).take(2)
        assertEquals(setOf(sport.id, food.id), pair.map { it.id }.toSet())
        assertTrue(pair.all { it.recommendationReason == RecommendationReason.SELECTED.label })
        val both = videos.save(Video(category = "Мемы", tags = "спорт, еда"))
        videos.save(Video(category = "Музыка", views = 9000))
        val next = videoRecommendation.recommended(20, viewer).take(2)
        assertTrue(next.all { it.id in setOf(sport.id, food.id, both.id) })
    }

    @Test
    fun `soft topic fallback keeps hard exclusions and session boundaries`() {
        val viewer = user("soft-fallback")
        fun clip() = videos.save(Video(category = "Игры", tags = "игра, видео")).id!!
        videoInteraction.notInterested(clip(), viewer)
        views.save(VideoView(userId = viewer.id, videoId = clip()))
        reports.save(VideoReport(userId = viewer.id, videoId = clip(), reason = "test"))
        videos.save(Video(category = "Игры", status = VideoStatus.QUARANTINED))
        videos.save(Video(category = "Игры", processingStatus = VideoProcessingStatus.FAILED))
        val eligible = (1..42).map { clip() }
        val unrelated = videos.save(Video(category = "Спорт", tags = "видео")).id!!
        val first = videoRecommendation.recommendationPage(viewer, null, 0)
        assertEquals(unrelated, first.items.first().id)
        val second = videoRecommendation.recommendationPage(viewer, first.sessionId, 1)
        assertTrue(second.items.all { it.recommendationReason == RecommendationReason.FALLBACK.label })
        val last = videoRecommendation.recommendationPage(viewer, first.sessionId, 2)
        assertEquals(listOf(20, 20, 3), listOf(first, second, last).map { it.items.size })
        assertTrue(first.hasMore && second.hasMore && !last.hasMore)
        assertEquals((eligible + unrelated).toSet(), (first.items + second.items + last.items).map { it.id }.toSet())
        assertEquals(listOf(eligible.last()), videoRecommendation.recommended(20, viewer,
            (eligible.dropLast(1) + unrelated).toSet()).map { it.id })
    }
}
