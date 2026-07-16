package com.tgfeed.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

data class RegisterRequest(
    @field:NotBlank
    @field:Size(min = 3, max = 50)
    @field:Pattern(regexp = "^[\\p{L}\\p{N}_.-]+$", message = "must contain only letters, numbers, dot, dash or underscore")
    val username: String,

    @field:NotBlank
    @field:Size(min = 8, max = 128)
    val password: String
)

data class LoginRequest(
    @field:NotBlank
    @field:Size(max = 50)
    val username: String,

    @field:NotBlank
    @field:Size(max = 128)
    val password: String
)

data class AuthResponse(
    val token: String,
    val username: String,
    val role: String,
    val expiresAt: Long
)

data class OnboardingRequest(
    @field:Size(min = 3, max = 12)
    val interests: List<
        @NotBlank
        @Size(max = 50)
        String
    > = emptyList()
)
