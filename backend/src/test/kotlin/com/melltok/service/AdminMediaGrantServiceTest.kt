package com.melltok.service

import com.melltok.exception.UnauthorizedException
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class AdminMediaGrantServiceTest {
    @Test
    fun `grant is scoped to one video and random per issue`() {
        val service = AdminMediaGrantService()
        val first = service.issue(10)
        val second = service.issue(10)
        assertDoesNotThrow { service.requireValid(first, 10) }
        assertDoesNotThrow { service.requireValid(second, 10) }
        assertThrows(UnauthorizedException::class.java) { service.requireValid(first, 11) }
        assertThrows(UnauthorizedException::class.java) { service.requireValid("invalid", 10) }
    }
}
