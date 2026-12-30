package com.melltok.config

import com.melltok.dto.AuthResponse
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.time.Instant
import java.util.Collections

private const val SESSION = "melltok_session"

@Component
class SessionCookies(
    @Value("\${app.cookie-secure:true}") private val secure: Boolean,
    private val accessPolicy: AccessPolicy,
    @Value("\${app.frontend-origin:http://localhost:5173}") frontendOrigin: String
) : OncePerRequestFilter() {
    private val origins = frontendOrigin.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun issue(response: HttpServletResponse, auth: AuthResponse) =
        write(response, auth.token, (auth.expiresAt - Instant.now().epochSecond).coerceAtLeast(0))

    fun clear(response: HttpServletResponse) = write(response, "", 0)

    private fun write(response: HttpServletResponse, value: String, seconds: Long) {
        val cookie = ResponseCookie.from(SESSION, value).httpOnly(true).secure(secure)
            .sameSite("Lax").path("/api").maxAge(seconds).build()
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString())
    }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val jwt = request.cookies?.firstOrNull { it.name == SESSION }?.value?.takeIf { it.isNotBlank() }
        val origin = request.getHeader(HttpHeaders.ORIGIN)
        val authRoute = request.requestURI.startsWith("/api/auth/")
        val explicit = request.getHeader(HttpHeaders.AUTHORIZATION)
        if (authRoute || jwt != null || explicit != null || request.requestURI.startsWith("/api/admin/") ||
            (accessPolicy.closed && request.requestURI.startsWith("/api/"))) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        }
        // A non-simple header requires CORS preflight. Also protect sign-in before a cookie exists.
        if (request.method !in setOf("GET", "HEAD", "OPTIONS") &&
            (jwt != null || origin != null || (authRoute && request.method == "POST")) &&
            (request.getHeader("X-MellTok-Request") != "1" || (origin != null && origin !in origins))) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN)
            return
        }
        // Only one identity may be presented, including on non-auth API routes.
        if (jwt != null && explicit != null && explicit != "Bearer $jwt") {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED)
            return
        }
        if (jwt == null || explicit != null) {
            chain.doFilter(request, response)
            return
        }
        // Keep the existing controller and service authorization checks for both transports.
        val wrapped = object : HttpServletRequestWrapper(request) {
            override fun getHeader(name: String): String? =
                if (name.equals(HttpHeaders.AUTHORIZATION, true)) "Bearer $jwt" else super.getHeader(name)

            override fun getHeaders(name: String) =
                if (name.equals(HttpHeaders.AUTHORIZATION, true)) Collections.enumeration(listOf("Bearer $jwt"))
                else super.getHeaders(name)

            override fun getHeaderNames() =
                Collections.enumeration(super.getHeaderNames().toList() + HttpHeaders.AUTHORIZATION)
        }
        chain.doFilter(wrapped, response)
    }
}
