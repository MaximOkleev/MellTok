package com.tgfeed.service

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Service
class AuthService(
    @Value("\${admin.username:admin}") private val adminUsername: String,
    @Value("\${admin.password:admin}") private val adminPassword: String
) {
    private val activeTokens = ConcurrentHashMap.newKeySet<String>()

    fun login(username: String, password: String): String? {
        if (username != adminUsername || password != adminPassword) return null
        val token = UUID.randomUUID().toString()
        activeTokens.add(token)
        return token
    }

    fun requireToken(authHeader: String?) {
        val token = authHeader
            ?.removePrefix("Bearer ")
            ?.trim()

        if (token.isNullOrBlank() || !activeTokens.contains(token)) {
            throw IllegalArgumentException("Unauthorized")
        }
    }
}
