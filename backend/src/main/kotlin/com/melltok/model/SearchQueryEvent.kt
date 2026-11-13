package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(
    name = "search_query_events",
    indexes = [
        Index(name = "idx_search_query_events_user", columnList = "user_id"),
        Index(name = "idx_search_query_events_query", columnList = "query"),
        Index(name = "idx_search_query_events_searched_at", columnList = "searched_at")
    ]
)
class SearchQueryEvent(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,

    @Column(name = "user_id")
    var userId: Long? = null,

    @Column(nullable = false, length = 255)
    var query: String,

    @Column(length = 50)
    var category: String? = null,

    @Column(length = 50)
    var tag: String? = null,

    @Column(name = "result_count", nullable = false)
    var resultCount: Int = 0,

    @Column(name = "searched_at", nullable = false)
    var searchedAt: Instant = Instant.now()
)
