package com.melltok.service

import com.melltok.model.Video
import com.melltok.repository.SearchQueryEventRepository
import com.melltok.repository.VideoRepository
import org.junit.jupiter.api.Assertions.*
import java.util.UUID
import java.time.Instant
import org.springframework.data.domain.PageRequest
import io.micrometer.core.instrument.MeterRegistry
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@Transactional
class SearchAnalyticsTest @Autowired constructor(
    private val events: SearchQueryEventRepository,
    private val query: VideoQueryService,
    private val videos: VideoRepository,
    private val metrics: MeterRegistry
) {
    @Test
    fun `only initial search contributes totals even when later pages are empty or retried`() {
        val counter = metrics.counter("search_cards_returned")
        val before = counter.count()
        repeat(3) { videos.saveAndFlush(Video(caption = "analyticsfixture")) }
        val pages = listOf(0, 1, 1, 2, 2).map {
            query.search("analyticsfixture", null, null, "latest", it, 2, null, metadataOnly = true)
        }
        assertEquals(listOf(2, 1, 1, 0, 0), pages.map { it.items.size })
        assertEquals(4.0, counter.count() - before)
        assertTrue(pages.all { it.total == 3L })
        assertEquals(listOf(3), events.findAll().filter { it.query == "analyticsfixture" }.map { it.resultCount })
        query.search("genuinezero", null, null, "latest", 0, 2, null, metadataOnly = true)
        assertEquals(listOf(0), events.findAll().filter { it.query == "genuinezero" }.map { it.resultCount })
        val zeros = events.topZeroResultQueries(Instant.EPOCH, PageRequest.of(0, 100)).map { it.name }
        assertTrue("genuinezero" in zeros)
        assertFalse("analyticsfixture" in zeros)
    }

    @Test
    fun `retrying an initial request reuses the event while a fresh action counts again`() {
        val request = UUID.randomUUID()
        for (id in listOf(request, request, UUID.randomUUID())) {
            query.search("sameaction", null, null, "latest", 0, 2, null, metadataOnly = true, searchId = id)
        }
        assertEquals(2, events.findAll().count { it.query == "sameaction" })
    }
}
