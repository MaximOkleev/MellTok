package com.melltok.config

import io.micrometer.core.instrument.MeterRegistry
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.servlet.HandlerMapping
import java.util.UUID

@Component
class OperationLoggingFilter(
    private val registry: MeterRegistry
) : OncePerRequestFilter() {
    private val log = LoggerFactory.getLogger(javaClass)
    private val validId = Regex("[A-Za-z0-9._-]{1,64}")

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val started = System.nanoTime()
        val correlationId = request.getHeader("X-Correlation-ID")?.takeIf(validId::matches)
            ?: UUID.randomUUID().toString()
        response.setHeader("X-Correlation-ID", correlationId)
        val previousId = MDC.get("correlationId")
        MDC.put("correlationId", correlationId)
        try {
            try {
                filterChain.doFilter(request, response)
            } finally {
                recordRequest(request, response, started, correlationId)
            }
        } finally {
            if (previousId == null) MDC.remove("correlationId") else MDC.put("correlationId", previousId)
        }
    }

    private fun recordRequest(
        request: HttpServletRequest,
        response: HttpServletResponse,
        started: Long,
        correlationId: String
    ) {
        val durationMs = (System.nanoTime() - started) / 1_000_000
        if (response.status >= 400) {
            registry.counter(
                "http_errors_total",
                "method", request.method,
                "status", response.status.toString()
            ).increment()
        }
        log.info(
            "operation=http_request method={} endpoint={} status={} durationMs={} correlationId={}",
            request.method,
            request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) ?: "unmatched",
            response.status,
            durationMs,
            correlationId
        )
    }
}
