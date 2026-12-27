package com.melltok.repository

import com.melltok.model.SearchQueryEvent
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface SearchQueryEventRepository : JpaRepository<SearchQueryEvent, Long> {
    fun deleteAllByUserId(userId: Long)
    fun countBySearchedAtAfter(since: Instant): Long
    fun countBySearchedAtAfterAndResultCount(since: Instant, resultCount: Int): Long

    @Query(
        """
        select q.query as name, count(q) as total
        from SearchQueryEvent q
        where q.searchedAt >= :since and q.resultCount = 0 and q.query <> ''
        group by q.query
        order by count(q) desc, q.query
        """
    )
    fun topZeroResultQueries(@Param("since") since: Instant, pageable: Pageable): List<StatCountProjection>
}
