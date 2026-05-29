package com.tgfeed.dto

data class AdminUserDto(
    val id: Long,
    val username: String,
    val role: String,
    val createdAt: String
)

data class ChangePasswordRequest(
    val oldPassword: String,
    val newPassword: String
)

data class UpdateUserRoleRequest(
    val role: String
)

data class UpdateVideoMetaRequest(
    val caption: String?,
    val category: String?,
    val tags: String?
)