package com.melltok.config

import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.io.ClassPathResource

@Configuration
class PostgresPreflight {
    @Bean
    fun checkedMigration() = FlywayMigrationStrategy { flyway ->
        flyway.configuration.dataSource.connection.use { connection ->
            if (connection.metaData.databaseProductName == "PostgreSQL") {
                val sql = ClassPathResource("preflight/postgres-locale.sql").getContentAsString(Charsets.UTF_8)
                connection.createStatement().use { it.execute(sql) }
            }
        }
        flyway.migrate()
    }
}
