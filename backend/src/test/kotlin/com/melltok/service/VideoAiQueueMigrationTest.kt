package com.melltok.service

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID

class VideoAiQueueMigrationTest {
    @Test
    fun `V24 migrates existing V23 active jobs without rewriting finished history or manual metadata`() {
        assumeTrue(System.getenv("MELLTOK_DISPOSABLE_POSTGRES") == "true")
        val url = requireNotNull(System.getenv("SPRING_DATASOURCE_URL"))
        require(url.startsWith("jdbc:postgresql://127.0.0.1:"))
        val user = requireNotNull(System.getenv("SPRING_DATASOURCE_USERNAME"))
        val password = requireNotNull(System.getenv("SPRING_DATASOURCE_PASSWORD"))
        val schema = "melltok_queue_test_" + UUID.randomUUID().toString().replace("-", "")
        val flyway = Flyway.configure().dataSource(url, user, password).schemas(schema).defaultSchema(schema)
        try {
            flyway.target("23").load().migrate()
            DriverManager.getConnection(url, user, password).use { connection ->
                connection.createStatement().use { sql ->
                    sql.executeUpdate("""
                        INSERT INTO $schema.videos(id, stored_file_name, ai_status, processing_status, category, category_source)
                        VALUES (101,'old-running.mp4','RUNNING','READY','Игры','MANUAL'),
                               (102,'old-pending.mp4','PENDING','READY',null,'IMPORT'),
                               (103,'old-finished.mp4','READY','READY','Спорт','AI'),
                               (104,'old-queued.mp4','PENDING','READY',null,'IMPORT')
                    """.trimIndent())
                    sql.executeUpdate("""
                        INSERT INTO $schema.video_ai_jobs(id,status,video_ids,active_key,attempts,created_at,updated_at,lease_until)
                        VALUES ('old-running','PROCESSING','101,102','old-key',2,now(),now(),now()+interval '1 hour'),
                               ('old-queued','QUEUED','104','queued-key',0,now(),now(),null),
                               ('old-finished','READY','103',null,1,now(),now(),null)
                    """.trimIndent())
                }
            }
            Flyway.configure().dataSource(url, user, password).schemas(schema).defaultSchema(schema).load().migrate()
            DriverManager.getConnection(url, user, password).use { connection ->
                connection.createStatement().use { sql ->
                    fun query(q: String): List<String> = sql.executeQuery(q).use { rows ->
                        buildList { while (rows.next()) add(rows.getString(1)) }
                    }
                    assertEquals(listOf("29"), query("select version from $schema.flyway_schema_history where success order by installed_rank desc limit 1"))
                    assertEquals(listOf("4"), query("select count(*) from $schema.videos where publication_rights is null and source_author is null"))
                    assertEquals(listOf("READY:1", "QUEUED:0", "QUEUED:2"),
                        query("select status||':'||attempts from $schema.video_ai_jobs order by id"))
                    assertEquals(listOf("old-queued:104:PENDING", "old-running:101:PENDING", "old-running:102:PENDING"),
                        query("select job_id||':'||video_id||':'||status from $schema.video_ai_job_items order by job_id,video_id"))
                    assertEquals(listOf("PENDING:READY:Игры:MANUAL"),
                        query("select ai_status||':'||processing_status||':'||category||':'||category_source from $schema.videos where id=101"))
                    assertEquals(listOf("READY:Спорт"),
                        query("select ai_status||':'||category from $schema.videos where id=103"))
                }
            }
        } finally {
            DriverManager.getConnection(url, user, password).use { connection ->
                connection.createStatement().use { it.executeUpdate("DROP SCHEMA IF EXISTS $schema CASCADE") }
            }
        }
    }
}
