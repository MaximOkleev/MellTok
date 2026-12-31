package com.melltok.service

import com.melltok.config.PostgresPreflight
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.sql.SQLException
import java.util.UUID

class PostgresPreflightTest {
    @Test
    fun `reject C before Flyway creates any table and preserve the original database`() {
        assumeTrue(System.getenv("MELLTOK_DISPOSABLE_POSTGRES") == "true")
        val url = requireNotNull(System.getenv("SPRING_DATASOURCE_URL"))
        require(url.startsWith("jdbc:postgresql://127.0.0.1:"))
        val user = System.getenv("SPRING_DATASOURCE_USERNAME")
        val password = System.getenv("SPRING_DATASOURCE_PASSWORD")
        val db = "locale_test_" + UUID.randomUUID().toString().replace("-", "")
        val badUrl = url.substringBeforeLast('/') + "/" + db
        DriverManager.getConnection(url, user, password).use { admin ->
            admin.createStatement().use { sql ->
                sql.execute("create database $db template template0 encoding 'UTF8' lc_collate 'C' lc_ctype 'C'")
                try {
                    val flyway = Flyway.configure().dataSource(badUrl, user, password).load()
                    val error = assertThrows(SQLException::class.java) {
                        PostgresPreflight().checkedMigration().migrate(flyway)
                    }
                    assertTrue(error.message.orEmpty().contains("Cyrillic lower()"))
                    DriverManager.getConnection(badUrl, user, password).use { dbConn ->
                        dbConn.createStatement().use { check ->
                            check.executeQuery("select count(*) from pg_tables where schemaname='public'").use {
                                assertTrue(it.next())
                                assertEquals(0, it.getInt(1))
                            }
                        }
                    }
                } finally {
                    sql.execute("drop database $db")
                }
            }
        }
    }
}
