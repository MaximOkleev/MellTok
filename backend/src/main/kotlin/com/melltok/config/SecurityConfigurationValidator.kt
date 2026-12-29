package com.melltok.config

import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.net.URI

@Component
class SecurityConfigurationValidator(
    @Value("\${importer.token}") private val importToken: String,
    @Value("\${jwt.secret}") private val jwtSecret: String,
    @Value("\${app.frontend-origin}") private val frontendOrigin: String,
    @Value("\${importer.strict-media:false}") private val strictMedia: Boolean = false,
    @Value("\${search.vision.mode:auto}") private val searchMode: String = "auto",
    @Value("\${search.vision.token:}") private val searchToken: String = ""
) {
    @PostConstruct
    fun validate() {
        require(importToken.trim().length >= 24) { "IMPORT_TOKEN must contain at least 24 characters" }
        require(importToken != jwtSecret) { "IMPORT_TOKEN and JWT_SECRET must be independent" }
        if (strictMedia && searchMode.equals("extended", true)) require(searchToken.trim().length >= 24 &&
            searchToken != importToken && searchToken != jwtSecret) { "Extended cloud search requires a separate CLOUD_SEARCH_TOKEN" }
        require(frontendOrigin.split(',').all { value ->
            val uri = runCatching { URI(value.trim()) }.getOrNull()
            uri != null && uri.scheme in setOf("http", "https") && !uri.host.isNullOrEmpty() &&
                uri.rawUserInfo == null && uri.rawPath.isNullOrEmpty() &&
                uri.rawQuery == null && uri.rawFragment == null && (uri.port == -1 || uri.port in 1..65535)
        }) { "FRONTEND_ORIGIN must list explicit HTTP(S) origins without paths or credentials" }
    }
}
