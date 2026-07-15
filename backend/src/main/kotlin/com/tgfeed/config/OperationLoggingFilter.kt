package com.tgfeed.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
class OperationLoggingFilter : OncePerRequestFilter() {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val started = System.nanoTime()
        try {
            filterChain.doFilter(request, response)
        } finally {
            val durationMs = (System.nanoTime() - started) / 1_000_000
            val videoId = Regex("/videos/(\\d+)").find(request.requestURI)?.groupValues?.get(1)
            log.info(
                "operation=http_request method={} endpoint={} status={} durationMs={} client={} userId={} videoId={}",
                request.method,
                request.requestURI,
                response.status,
                durationMs,
                request.remoteAddr,
                request.getAttribute("userId") ?: "anonymous",
                videoId ?: "none"
            )
        }
    }
}
