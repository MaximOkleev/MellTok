package com.melltok.service

import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import java.util.UUID

class V23RepairTest {
    @Test
    fun `V23 overlap fails V24 before repair and upgrades through V30 after repair`() {
        assumeTrue(System.getenv("MELLTOK_DISPOSABLE_POSTGRES") == "true")
        val url = requireNotNull(System.getenv("SPRING_DATASOURCE_URL"))
        require(url.startsWith("jdbc:postgresql://127.0.0.1:"))
        val user = System.getenv("SPRING_DATASOURCE_USERNAME")
        val password = System.getenv("SPRING_DATASOURCE_PASSWORD")
        val name = "melltok_v23_copy_" + UUID.randomUUID().toString().replace("-", "")
        val copy = url.substringBeforeLast('/') + "/" + name
        fun flyway() = Flyway.configure().dataSource(copy, user, password)
        val repair = Files.readString(Path.of("../scripts/v23/repair.sql"))
        val inspect = Files.readString(Path.of("../scripts/v23/inspect.sql"))
        DriverManager.getConnection(url, user, password).use { admin ->
            admin.createStatement().use { ddl ->
                ddl.execute("create database $name template template0")
                try {
                    flyway().target("23").load().migrate()
                    DriverManager.getConnection(copy, user, password).use { conn ->
                        conn.createStatement().use { sql ->
                            fun rows(q: String) = sql.executeQuery(q).use { rs ->
                                buildList { while (rs.next()) add(rs.getString(1)) }
                            }
                            sql.execute("""insert into video_ai_jobs
                                (id,status,video_ids,attempts,reprocess,created_at,updated_at) values
                                ('a','PROCESSING','1, 2,3',2,false,now(),now()),
                                ('b','QUEUED','2,4',1,true,now(),now()),
                                ('c','QUEUED','3',0,false,now(),now()),
                                ('d','READY','3',3,false,now(),now())""")
                            assertEquals(listOf("2","3"), rows(inspect))
                            val failure = assertThrows(FlywayException::class.java) { flyway().load().migrate() }
                            assertTrue(generateSequence<Throwable>(failure) { it.cause }
                                .any { it is SQLException && it.sqlState == "23505" })
                            assertThrows(SQLException::class.java) { sql.execute(repair) }
                            sql.execute("set melltok.confirm_copy = '$name'")
                            sql.execute("update video_ai_jobs set video_ids='3,?' where id='c'")
                            assertThrows(SQLException::class.java) { sql.execute(repair) }
                            sql.execute("update video_ai_jobs set video_ids='3' where id='c'")
                            repeat(2) { sql.execute(repair) }
                            assertTrue(rows(inspect).isEmpty())
                            assertEquals(listOf("1, 2,3", "2,4", "3"), rows(
                                "select original->>'video_ids' from melltok_v23_job_history order by job_id"))
                            flyway().load().migrate()
                            assertEquals(listOf("30"), rows("select version from flyway_schema_history order by installed_rank desc limit 1"))
                            assertEquals(listOf("a1", "b2", "a3", "b4"), rows(
                                "select job_id||video_id from video_ai_job_items where status='PENDING' order by video_id"))
                            assertEquals(listOf("QUEUED2","QUEUED1","FAILED0","READY3"),
                                rows("select status||attempts from video_ai_jobs order by id"))
                            assertThrows(SQLException::class.java) { sql.execute(repair) }
                        }
                    }
                } finally {
                    ddl.execute("drop database $name")
                }
            }
        }
    }
}
