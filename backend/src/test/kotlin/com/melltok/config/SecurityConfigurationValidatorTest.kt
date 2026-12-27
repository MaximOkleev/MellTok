package com.melltok.config

import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class SecurityConfigurationValidatorTest {
    private val secret = "s".repeat(40)
    private fun validate(origins: String, token: String = "i".repeat(32)) =
        SecurityConfigurationValidator(token, secret, origins).validate()

    @Test
    fun `configuration accepts explicit local and HTTPS origins`() {
        validate("http://127.0.0.1:15173, http://localhost:15173")
        validate("https://melltok.example")
    }

    @Test
    fun `ambiguous origins and shared service credentials prevent startup`() {
        for (origin in listOf("", "*", "null", "https://example.test/api", "https://user@example.test",
            "https://example.test?test", "https://example.test#fragment", "https://example.test:70000")) {
            assertThrows(IllegalArgumentException::class.java) { validate(origin) }
        }
        for (token in listOf(secret, " ".repeat(32))) {
            assertThrows(IllegalArgumentException::class.java) { validate("https://example.test", token) }
        }
    }
}
