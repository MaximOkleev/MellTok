package com.melltok.repository

import com.melltok.model.VideoAiJob
import com.melltok.model.VideoAiJobStatus
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface VideoAiJobRepository : JpaRepository<VideoAiJob, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from VideoAiJob j where j.id = :id")
    fun lockById(@Param("id") id: String): VideoAiJob?

    fun findByActiveKey(activeKey: String): VideoAiJob?
    fun findAllByStatusIn(statuses: Collection<VideoAiJobStatus>): List<VideoAiJob>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select j from VideoAiJob j
        where j.status = :queued
           or (j.status = :processing and j.leaseUntil < :now)
        order by j.createdAt asc
        """
    )
    fun findClaimable(
        @Param("queued") queued: VideoAiJobStatus,
        @Param("processing") processing: VideoAiJobStatus,
        @Param("now") now: Instant,
        pageable: Pageable
    ): List<VideoAiJob>
}
