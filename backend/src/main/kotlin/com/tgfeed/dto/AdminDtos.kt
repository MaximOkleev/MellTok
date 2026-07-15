package com.tgfeed.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class AdminUserDto(
    val id: Long,
    val username: String,
    val role: String,
    val createdAt: String
)

data class ChangePasswordRequest(
    @field:NotBlank
    @field:Size(max = 128)
    val oldPassword: String,
    @field:Size(min = 8, max = 128)
    val newPassword: String
)

data class UpdateUserRoleRequest(
    @field:NotBlank
    val role: String
)

data class UpdateVideoMetaRequest(
    @field:Size(max = 2000)
    val caption: String?,
    @field:Size(max = 50)
    val category: String?,
    @field:Size(max = 500)
    val tags: String?
)

data class UpdateVideoStatusRequest(
    @field:NotBlank
    val status: String
)

data class ResolveReportRequest(
    @field:Size(max = 500)
    val resolution: String? = null
)
