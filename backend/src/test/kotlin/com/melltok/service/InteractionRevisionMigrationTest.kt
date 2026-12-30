package com.melltok.service

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID

class InteractionRevisionMigrationTest {
    @Test
    fun `V31 reconciles existing likes and preserves historical views rewards and pages`() {
        assumeTrue(System.getenv("MELLTOK_DISPOSABLE_POSTGRES") == "true")
        val url = requireNotNull(System.getenv("SPRING_DATASOURCE_URL"))
        require(url.startsWith("jdbc:postgresql://127.0.0.1:"))
        val user = requireNotNull(System.getenv("SPRING_DATASOURCE_USERNAME"))
        val password = requireNotNull(System.getenv("SPRING_DATASOURCE_PASSWORD"))
        val schema = "y4_migration_" + UUID.randomUUID().toString().replace("-", "")
        fun connection() = DriverManager.getConnection(url, user, password)
        try {
            Flyway.configure().dataSource(url, user, password).schemas(schema).defaultSchema(schema).target("30").load().migrate()
            connection().use { c -> c.createStatement().use { q ->
                q.executeUpdate("insert into $schema.users(id,username,password_hash,role) values(1,'old','unused','USER')")
                q.executeUpdate("insert into $schema.videos(id,stored_file_name,likes,views) values(7,'legacy.mp4',99,12)")
                q.executeUpdate("insert into $schema.video_likes(user_id,video_id) values(1,7)")
                q.executeUpdate("insert into $schema.video_views(user_id,video_id) values(1,7)")
                q.executeUpdate("insert into $schema.video_progress(user_id,video_id,position_sec,max_position_sec,rewarded_25) values(1,7,30,80,true)")
                q.executeUpdate("insert into $schema.recommendation_deliveries(user_id,session_id,video_id,page_number,has_more,delivered_at) values(1,'00000000-0000-0000-0000-000000000001',7,1,true,now())")
            }}
            Flyway.configure().dataSource(url, user, password).schemas(schema).defaultSchema(schema).load().migrate()
            connection().use { c -> c.createStatement().use { q ->
                fun value(sql: String) = q.executeQuery(sql).use { r -> check(r.next()); r.getString(1) }
                assertEquals("1:12", value("select likes||':'||views from $schema.videos where id=7"))
                assertEquals("true:true:0", value("select counted_view::text||':'||rewarded25::text||':'||history_generation from $schema.video_user_revisions where user_id=1 and video_id=7"))
                assertEquals("30:80", value("select position_sec||':'||max_position_sec from $schema.video_progress where user_id=1 and video_id=7"))
                assertEquals("1:true", value("select page_number||':'||has_more::text from $schema.recommendation_pages where user_id=1"))
            }}
        } finally {
            connection().use { c -> c.createStatement().use { it.executeUpdate("drop schema if exists $schema cascade") } }
        }
    }
}
