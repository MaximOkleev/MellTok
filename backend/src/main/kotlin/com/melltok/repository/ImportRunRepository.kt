package com.melltok.repository

import com.melltok.model.ImportRun
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface ImportRunTotalsProjection {
    val downloaded: Long
    val registered: Long
    val skipped: Long
    val errors: Long
    val previewed: Long
}

interface ImportRunRepository : JpaRepository<ImportRun, Long> {
    @Query(
        """
        select coalesce(sum(i.downloaded), 0) as downloaded,
               coalesce(sum(i.registered), 0) as registered,
               coalesce(sum(i.skipped), 0) as skipped,
               coalesce(sum(i.errors), 0) as errors,
               coalesce(sum(i.previewed), 0) as previewed
        from ImportRun i where i.createdAt >= :since
        """
    )
    fun totalsSince(@Param("since") since: Instant): ImportRunTotalsProjection
}
