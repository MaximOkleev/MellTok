package com.melltok.repository

import com.melltok.model.VideoAiRemoteWorker
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

interface VideoAiRemoteWorkerRepository : JpaRepository<VideoAiRemoteWorker, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from VideoAiRemoteWorker w where w.id = :id")
    fun lockById(@Param("id") id: String): VideoAiRemoteWorker?

    fun countByLastSeenAtAfter(since: Instant): Long
}
