package com.melltok.config

import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class SecurityConfigurationValidator(
    @Value("\${importer.token}") private val importToken: String
) {
    @PostConstruct
    fun validate() {
        require(importToken.length >= 24) { "IMPORT_TOKEN must contain at least 24 characters" }
    }
}
