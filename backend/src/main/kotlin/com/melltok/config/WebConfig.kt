package com.melltok.config

import com.melltok.service.AuthService
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Configuration
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.CorsRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.config.annotation.InterceptorRegistry

@Configuration
class WebConfig(
    @Value("\${app.frontend-origin:http://localhost:5173}") private val frontendOrigin: String,
    private val rateLimitInterceptor: RateLimitInterceptor,
    private val auth: AuthService,
    private val accessPolicy: AccessPolicy
) : WebMvcConfigurer {
    override fun addCorsMappings(registry: CorsRegistry) {
        registry.addMapping("/api/**")
            .allowedOrigins(*frontendOrigin.split(",").map { it.trim() }.filter { it.isNotBlank() }.toTypedArray())
            .allowedMethods("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
            .allowedHeaders("Authorization", "Content-Type", "Accept", "Range", "If-Range",
                "X-MellTok-Request", "X-MellTok-User", "X-Correlation-ID")
            .exposedHeaders("Content-Type", "Accept-Ranges", "Content-Range", "Content-Length", "X-Correlation-ID")
            .allowCredentials(true)
            .maxAge(3600)
    }

    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(rateLimitInterceptor).addPathPatterns("/api/**", "/internal/**")
        if (accessPolicy.closed) {
            registry.addInterceptor(object : HandlerInterceptor {
                override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
                    response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store")
                    if (request.method == "OPTIONS") return true
                    if (request.requestURI.startsWith("/api/admin/")) auth.requireAdmin(request.getHeader(HttpHeaders.AUTHORIZATION))
                    else auth.requireUser(request.getHeader(HttpHeaders.AUTHORIZATION))
                    return true
                }
            }).addPathPatterns("/api/**").excludePathPatterns("/api/auth/access-mode", "/api/auth/login",
                "/api/auth/register", "/api/auth/logout")
        }
        // Bound avatar requests before lazy multipart parsing, including in open mode.
        val avatars = java.util.concurrent.Semaphore(2)
        registry.addInterceptor(object : HandlerInterceptor {
            override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
                if (request.method != "POST") return true
                auth.requireUser(request.getHeader(HttpHeaders.AUTHORIZATION))
                if (request.contentLengthLong > 3L * 1024 * 1024)
                    throw com.melltok.exception.AccountInputException("AVATAR_INVALID", "Avatar exceeds size limit")
                if (!avatars.tryAcquire()) throw com.melltok.exception.TooManyRequestsException("Upload limit")
                request.setAttribute("avatar.transfer", true)
                return true
            }
            override fun afterCompletion(request: HttpServletRequest, response: HttpServletResponse,
                                         handler: Any, ex: Exception?) {
                if (request.getAttribute("avatar.transfer") == true) {
                    request.removeAttribute("avatar.transfer")
                    avatars.release()
                }
            }
        }).addPathPatterns("/api/auth/avatar")
        // Lazy multipart resolution lets us check the role before reading file parts.
        // The controller checks again after the upload, since roles can change meanwhile.
        val transfers = java.util.concurrent.Semaphore(5)
        registry.addInterceptor(object : HandlerInterceptor {
            override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
                if (request.method == "POST") auth.requireAdmin(request.getHeader(HttpHeaders.AUTHORIZATION))
                if (request.method == "POST" && request.requestURI.endsWith("/upload-queue")) {
                    if (!transfers.tryAcquire()) throw com.melltok.exception.TooManyRequestsException("Upload limit")
                    request.setAttribute("manual.transfer", true)
                }
                return true
            }

            override fun afterCompletion(request: HttpServletRequest, response: HttpServletResponse,
                                         handler: Any, ex: Exception?) {
                if (request.getAttribute("manual.transfer") == true) {
                    request.removeAttribute("manual.transfer")
                    transfers.release()
                }
            }
        }).addPathPatterns("/api/admin/videos/upload", "/api/admin/videos/upload-queue")
    }
}
