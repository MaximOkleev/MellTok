package com.melltok.controller

import com.melltok.dto.*
import com.melltok.service.AuthService
import com.melltok.service.InvitationService
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/admin/invitations")
class AdminInvitationController(private val auth: AuthService, private val invites: InvitationService) {
    @GetMapping
    fun list(@RequestHeader("Authorization", required = false) authorization: String?): List<InvitationDto> {
        auth.requireAdmin(authorization)
        return invites.list()
    }

    @PostMapping
    fun create(@RequestHeader("Authorization", required = false) authorization: String?,
               @Valid @RequestBody request: CreateInvitationRequest): CreatedInvitationDto =
        invites.create(auth.requireAdmin(authorization).id, request)

    @PostMapping("/{id}/revoke")
    fun revoke(@RequestHeader("Authorization", required = false) authorization: String?, @PathVariable id: Long): InvitationDto =
        invites.revoke(id, auth.requireAdmin(authorization).id)
}
