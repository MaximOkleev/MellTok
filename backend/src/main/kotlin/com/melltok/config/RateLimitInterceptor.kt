package com.melltok.config

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerInterceptor
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@Component
class RateLimitInterceptor(
    @Value("\${app.rate-limit-window-seconds:60}") private val windowSeconds: Long
) : HandlerInterceptor {
    private data class Counter(val window: Long, var count: Int)
    private val counters = ConcurrentHashMap<String, Counter>()

    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        val rule = ruleFor(request.requestURI) ?: return true
        val currentWindow = Instant.now().epochSecond / windowSeconds.coerceAtLeast(1)
        val client = request.remoteAddr
        val key = "$client:${rule.first}"

        val counter = counters.compute(key) { _, previous ->
            if (previous == null || previous.window != currentWindow) Counter(currentWindow, 1)
            else previous.apply { count++ }
        }!!

        if (counters.size > 10_000) {
            counters.entries.removeIf { it.value.window < currentWindow - 1 }
        }

        if (counter.count <= rule.second) return true
        response.status = 429
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.setHeader("Retry-After", windowSeconds.toString())
        response.writer.write(
            "{\"code\":\"TOO_MANY_REQUESTS\",\"message\":\"Rate limit exceeded\",\"timestamp\":\"${Instant.now()}\",\"path\":\"${request.requestURI}\",\"details\":null,\"status\":429,\"error\":\"TOO_MANY_REQUESTS\"}"
        )
        return false
    }

    private fun ruleFor(path: String): Pair<String, Int>? = when {
        path == "/internal/worker/v1/download" -> "worker-media" to 20
        path.startsWith("/internal/worker/") -> "worker" to 120
        path.startsWith("/api/admin/invitations") -> "invitations" to 40
        path.startsWith("/api/auth/factor/") -> "factor" to 10
        path == "/api/auth/avatar" -> "avatar" to 20
        path == "/api/auth/login" || path == "/api/auth/register" -> "auth" to 20
        path == "/api/auth/change-password" -> "change-password" to 10
        path.endsWith("/report") -> "report" to 10
        path.endsWith("/impression") -> "impression" to 120
        path.endsWith("/recommended/page") -> "recommendations" to 60
        path.endsWith("/progress") -> "progress" to 120
        path.startsWith("/api/videos/search") -> "search" to 60
        path.contains("/import") -> "import" to 5
        path.contains("/ai-analyze") || path.contains("/reprocess") -> "ai" to 10
        else -> null
    }
}
