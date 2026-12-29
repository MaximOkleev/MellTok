package com.melltok.config

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.slf4j.MDC
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.web.servlet.HandlerMapping

@ExtendWith(OutputCaptureExtension::class)
class OperationLoggingFilterTest {
    @Test
    fun `request restores the enclosing correlation id even on failure`() {
        val metrics = SimpleMeterRegistry()
        val previous = MDC.get("correlationId")
        try {
            MDC.put("correlationId", "outer")
            val request = MockHttpServletRequest("GET", "/").apply {
                addHeader("X-Correlation-ID", "inner")
            }
            assertThrows(IllegalStateException::class.java) {
                OperationLoggingFilter(metrics).doFilter(request, MockHttpServletResponse()) { _, _ ->
                    assertEquals("inner", MDC.get("correlationId"))
                    error("test failure")
                }
            }
            assertEquals("outer", MDC.get("correlationId"))
        } finally {
            if (previous == null) MDC.remove("correlationId") else MDC.put("correlationId", previous)
            metrics.close()
        }
    }

    @Test
    fun `access log keeps route and request id without viewer or media details`(output: CapturedOutput) {
        val request = MockHttpServletRequest("GET", "/api/videos/91827364").apply {
            remoteAddr = "192.0.2.77"
            queryString = "q=sample-private-search"
            addHeader("X-Correlation-ID", "privacy-test")
            setAttribute("userId", 65438192L)
            setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/videos/{id}")
        }
        val response = MockHttpServletResponse()
        val metrics = SimpleMeterRegistry()
        try {
            OperationLoggingFilter(metrics).doFilter(request, response) { _, _ -> response.status = 404 }
            assertEquals(1.0, metrics.get("http_errors_total").tag("status", "404").counter().count())
        } finally {
            metrics.close()
        }
        assertEquals("privacy-test", response.getHeader("X-Correlation-ID"))
        val line = output.all.lineSequence().single { it.contains("operation=http_request") && it.contains("privacy-test") }
        assertTrue(line.contains("endpoint=/api/videos/{id} status=404"))
        for (detail in listOf("192.0.2.77", "91827364", "65438192", "sample-private-search")) {
            assertFalse(line.contains(detail))
        }
    }
}
