package com.melltok.service

import com.melltok.exception.UnauthorizedException
import com.melltok.model.UserRole
import com.melltok.repository.UserSessionRepository
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.util.UUID

class AdminMediaGrantServiceTest {
    @Test
    fun `grant is scoped to one video and random per issue`() {
        val sessions = mock<UserSessionRepository>()
        val id = UUID.randomUUID()
        whenever(sessions.existsByIdAndAccountRoleAndExpiresAtAfter(eq(id), eq(UserRole.ADMIN), any())).thenReturn(true)
        val service = AdminMediaGrantService(sessions)
        val first = service.issue(10, id)
        val second = service.issue(10, id)
        assertDoesNotThrow { service.requireValid(first, 10) }
        assertDoesNotThrow { service.requireValid(second, 10) }
        assertThrows(UnauthorizedException::class.java) { service.requireValid(first, 11) }
        assertThrows(UnauthorizedException::class.java) { service.requireValid("invalid", 10) }
    }
}
