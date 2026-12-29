package com.melltok.service

import jakarta.annotation.PostConstruct
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AiQueueControl(private val jdbc: JdbcTemplate) {
    // Flyway seeds the singleton in production. Hibernate creates an empty table in tests.
    @PostConstruct
    fun initialize() {
        jdbc.update("insert into video_ai_queue_control (id, paused) select 1, false where not exists (select 1 from video_ai_queue_control)")
    }

    // Serialize a pause with issuance only. Existing leases can still heartbeat and complete.
    fun pausedForClaim() = jdbc.queryForObject(
        "select paused from video_ai_queue_control where id = 1 for update", Boolean::class.java
    ) == true

    @Transactional
    fun setPaused(paused: Boolean) {
        jdbc.update("update video_ai_queue_control set paused = ? where id = 1", paused)
    }
}
