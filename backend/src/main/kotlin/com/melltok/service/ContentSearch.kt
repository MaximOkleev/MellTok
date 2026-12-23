package com.melltok.service

import com.melltok.model.Video
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.jpa.domain.Specification
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestTemplate
import java.time.Instant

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

    fun matches(text: String): List<String> {
        if (url.isBlank() || token.isBlank() || text.length !in 2..255 || text.none { it.isLetter() }) return emptyList()
        return try {
            val request = org.springframework.http.HttpEntity(mapOf("query" to text),
                org.springframework.http.HttpHeaders().apply { set("X-Import-Token", token) })
            client.postForObject("$url/search", request, Array<String>::class.java)
                .orEmpty().filter { it.isNotBlank() }.distinct().take(100)
        } catch (_: RestClientException) {
            metrics.counter("content_search_fallback").increment()
            emptyList()
        }
    }
}

// Visibility and filters are applied to the union in SQL, before counting or paging.
internal fun contentMatches(text: String, names: List<String>, relevance: Boolean) =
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
