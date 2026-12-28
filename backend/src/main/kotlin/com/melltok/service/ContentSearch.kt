package com.melltok.service

import com.fasterxml.jackson.databind.JsonNode
import com.melltok.model.Video
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.jpa.domain.Specification
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestTemplate
import java.time.Instant

data class SearchMoment(val timeSec: Double, val source: String)

@Service
class ContentSearch(
    @param:Value("\${search.vision.url:}") private val url: String,
    @param:Value("\${importer.token:}") private val token: String,
    private val metrics: MeterRegistry
) {
    private val client = RestTemplate(SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(350)
        setReadTimeout(1500)
    })

    // Keep insertion order for the SQL ranking. A null value is a legacy filename-only hit.
    fun matches(text: String, strict: Boolean = false): Map<String, SearchMoment?> {
        if (url.isBlank() || token.isBlank() || text.length !in 2..255 || text.none { it.isLetter() }) return emptyMap()
        return try {
            val request = org.springframework.http.HttpEntity(mapOf("query" to text, "includeMoments" to true, "strict" to strict),
                org.springframework.http.HttpHeaders().apply { set("X-Import-Token", token) })
            val rows = client.postForObject("$url/search", request, JsonNode::class.java)
            if (rows == null || !rows.isArray) return fallback()
            buildMap {
                for (row in rows) {
                    val name = row.textValue() ?: row.path("name").textValue() ?: continue
                    if (name.isBlank() || name.length > 255 || name.any { it == '/' || it == '\\' || it.isISOControl() }) continue
                    if (containsKey(name)) continue
                    if (row.isTextual) {
                        put(name, null)
                    } else {
                        val at = row.path("atSec").takeIf { it.isNumber }?.doubleValue() ?: continue
                        val source = row.path("source").textValue()
                        if (!at.isFinite() || at < 0 || at >= 86400) continue
                        if (source != "frame" && source != "speech" && source != "both") continue
                        put(name, SearchMoment(at, source))
                    }
                    if (size == 100) break
                }
            }
        } catch (_: RestClientException) {
            fallback()
        }
    }

    private fun fallback(): Map<String, SearchMoment?> {
        metrics.counter("content_search_fallback").increment()
        return emptyMap()
    }
}

// Visibility and filters are applied to the union in SQL, before counting or paging.
internal fun contentMatches(text: String, names: Collection<String>, relevance: Boolean) =
    Specification<Video> { root, query, cb ->
        val file = root.get<String>("storedFileName")
        fun contains(field: String) = cb.gt(cb.locate(cb.lower(cb.coalesce(root.get<String>(field), "")), text), 0)
        val literal = cb.or(contains("caption"), contains("category"), contains("tags"))
        val visual = if (names.isEmpty()) cb.disjunction() else file.`in`(names)
        if (relevance && query != null && query.resultType == Video::class.java) {
            val rank = cb.selectCase<Int>().`when`(literal, 0)
            names.forEachIndexed { index, name -> rank.`when`(cb.equal(file, name), index + 1) }
            query.orderBy(cb.asc(rank.otherwise(names.size + 1)),
                cb.desc(root.get<Instant>("createdAt")), cb.desc(root.get<Long>("id")))
        }
        cb.or(literal, visual)
    }
