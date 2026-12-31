package com.melltok.service

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.UUID

class DeletionReceiptMigrationTest {
    @Test
    fun `V32 commits precise deletion receipts and never records rolled back deletion`() {
        assumeTrue(System.getenv("MELLTOK_DISPOSABLE_POSTGRES") == "true")
        val url = requireNotNull(System.getenv("SPRING_DATASOURCE_URL"))
        require(url.startsWith("jdbc:postgresql://127.0.0.1:"))
        val user = requireNotNull(System.getenv("SPRING_DATASOURCE_USERNAME"))
        val password = requireNotNull(System.getenv("SPRING_DATASOURCE_PASSWORD"))
        val schema = "d04_" + UUID.randomUUID().toString().replace("-", "")
        val hash = "a".repeat(64)
        fun connect() = DriverManager.getConnection(url, user, password)
        try {
            val flyway = Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema)
            flyway.target("31").load().migrate()
            connect().use { c -> c.createStatement().use { q ->
                q.execute("insert into $schema.videos(id,telegram_message_id,source_chat_id,stored_file_name,file_hash,size_bytes) values(5,5,'fixture','tg_5.mp4','$hash',12)")
            }}
            Flyway.configure().dataSource(url,user,password).schemas(schema).defaultSchema(schema).load().migrate()
            connect().use { c -> c.createStatement().use { q ->
                fun value(sql: String) = q.executeQuery(sql).use { r -> check(r.next()); r.getString(1) }
                assertEquals("0",value("select count(*) from $schema.telegram_media_receipts"))
                q.execute("insert into $schema.telegram_media_receipts(video_id,message_id,source_chat_id,file_name,file_hash,size_bytes) values(5,15,'fixture','tg_5.mp4','$hash',12)")
                c.autoCommit = false
                q.execute("delete from $schema.videos where id=5")
                assertEquals("2",value("select count(*) from $schema.telegram_media_receipts where deleted_at is not null"))
                c.rollback()
                assertEquals("0",value("select count(*) from $schema.telegram_media_receipts where deleted_at is not null"))
                assertEquals("1",value("select count(*) from $schema.videos where id=5"))
                q.execute("delete from $schema.videos where id=5")
                c.commit()
                q.execute("insert into $schema.videos(id,telegram_message_id,source_chat_id,stored_file_name,file_hash,size_bytes) values(6,6,'fixture','tg_6.mp4','$hash',12)")
                c.commit()
                assertEquals("5,15",value("select string_agg(message_id::text,',' order by message_id) from $schema.telegram_media_receipts where deleted_at is not null and file_name='tg_5.mp4' and file_hash='$hash' and size_bytes=12 and video_id=5"))
                assertEquals("6",value("select id from $schema.videos where file_hash='$hash'"))
            }}
        } finally {
            connect().use { c -> c.createStatement().use { it.execute("drop schema if exists $schema cascade") } }
        }
    }
}
