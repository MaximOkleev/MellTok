package com.melltok.service

import tools.jackson.databind.JsonNode
import com.melltok.model.Video
import com.melltok.dto.SearchCoverage
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.jpa.domain.Specification
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestTemplate
import java.time.Instant

private fun JsonNode.textOrNull(): String? = if (isTextual) stringValue() else null

data class SearchMoment(val timeSec: Double, val source: String)
data class SearchMatches(val moments: Map<String, SearchMoment?>, val coverage: SearchCoverage,
                         val hashes: Map<String, String> = emptyMap())

@Service
class ContentSearch(
    @param:Value("\${search.vision.url:}") private val url: String,
    @param:Value("\${search.vision.token:}") private val token: String,
    private val metrics: MeterRegistry,
    @param:Value("\${search.vision.mode:auto}") private val mode: String = "auto"
) {
    init { require(mode.lowercase() in setOf("auto", "metadata", "extended")) { "Invalid search mode" } }

    private val client = RestTemplate(SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(350)
        setReadTimeout(1500)
    })

    // Keep insertion order for the SQL ranking. A null value is a legacy filename-only hit.
    fun matches(text: String, strict: Boolean = false, metadataOnly: Boolean = false): SearchMatches {
        if (metadataOnly || mode.equals("metadata", true) || text.length !in 2..255 || text.none { it.isLetter() })
            return SearchMatches(emptyMap(), SearchCoverage.METADATA)
        if (url.isBlank() || token.isBlank()) return if (mode.equals("extended", true)) fallback() else SearchMatches(emptyMap(), SearchCoverage.METADATA)
        return try {
            val request = org.springframework.http.HttpEntity(mapOf("query" to text, "includeMoments" to true, "strict" to strict),
                org.springframework.http.HttpHeaders().apply { set("X-Import-Token", token) })
            val response = client.postForEntity("$url/search", request, JsonNode::class.java)
            val rows = response.body
            if (rows == null || !rows.isArray) return fallback()
            val coverage = when (response.headers.getFirst("X-MellTok-Search-Coverage")) {
                null, "EXTENDED" -> SearchCoverage.EXTENDED
                "PARTIAL" -> SearchCoverage.PARTIAL
                else -> return fallback()
            }
            val hashes = linkedMapOf<String, String>()
            var rejected = false
            val matches = buildMap<String, SearchMoment?> {
                for (row in rows) {
                    val name = row.textOrNull() ?: row.path("name").textOrNull() ?: continue
                    if (name.isBlank() || name.length > 255 || name.any { it == '/' || it == '\\' || it.isISOControl() }) continue
                    if (containsKey(name)) continue
                    val digest = row.path("sha256").textOrNull()
                    if (digest != null && !digest.matches(Regex("[a-f0-9]{64}")) || mode.equals("extended", true) && digest == null) {
                        rejected = true
                        continue
                    }
                    if (row.isTextual) {
                        put(name, null)
                    } else {
                        val at = row.path("atSec").takeIf { it.isNumber }?.doubleValue() ?: continue
                        val source = row.path("source").textOrNull()
                        if (!at.isFinite() || at < 0 || at >= 86400) continue
                        if (source != "frame" && source != "speech" && source != "both") continue
                        put(name, SearchMoment(at, source))
                    }
                    if (digest != null) hashes[name] = digest
                    if (size == 100) break
                }
            }
            SearchMatches(matches, if (rejected) SearchCoverage.PARTIAL else coverage, hashes)
        } catch (_: RestClientException) {
            fallback()
        }
    }

    private fun fallback(): SearchMatches {
        metrics.counter("content_search_fallback").increment()
        return SearchMatches(emptyMap(), SearchCoverage.UNAVAILABLE)
    }
}

// Visibility and filters are applied to the union in SQL, before counting or paging.
internal fun contentMatches(text: String, names: Collection<String>, relevance: Boolean, hashes: Map<String, String> = emptyMap()) =
    Specification<Video> { root, query, cb ->
        val file = root.get<String>("storedFileName")
        fun contains(field: String) = cb.gt(cb.locate(cb.lower(cb.coalesce(root.get<String>(field), "")), text), 0)
        val literal = cb.or(contains("caption"), contains("category"), contains("tags"))
        // All metadata hits have equal relevance. Keep the recent index usable for LIMIT.
        if (names.isEmpty()) {
            if (relevance && query != null && query.resultType == Video::class.java) {
                query.orderBy(cb.desc(root.get<Instant>("createdAt")), cb.desc(root.get<Long>("id")))
            }
            return@Specification literal
        }
        val legacy = names.filterNot(hashes::containsKey)
        val bound = names.mapNotNull { name -> hashes[name]?.let { hash ->
            cb.and(cb.equal(file, name), cb.equal(root.get<String>("fileHash"), hash))
        } }
        val visual = cb.or(*(bound + if (legacy.isEmpty()) emptyList() else listOf(file.`in`(legacy))).toTypedArray())
        if (relevance && query != null && query.resultType == Video::class.java) {
            val rank = cb.selectCase<Int>().`when`(literal, 0)
            names.forEachIndexed { index, name -> rank.`when`(cb.equal(file, name), index + 1) }
            query.orderBy(cb.asc(rank.otherwise(names.size + 1)),
                cb.desc(root.get<Instant>("createdAt")), cb.desc(root.get<Long>("id")))
        }
        cb.or(literal, visual)
    }
