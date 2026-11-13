package com.melltok.model

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "import_runs", indexes = [Index(name = "idx_import_runs_created", columnList = "created_at")])
class ImportRun(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,

    @Column(nullable = false)
    var mode: String = "incremental",

    var downloaded: Int = 0,
    var registered: Int = 0,
    var skipped: Int = 0,
    var errors: Int = 0,
    var previewed: Int = 0,

    @Column(nullable = false)
    var createdAt: Instant = Instant.now()
)
