package com.melltok.repository

import com.melltok.model.User
import com.melltok.model.UserRole
import com.melltok.model.UserSession
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface UserSessionRepository : JpaRepository<UserSession, UUID> {
    // Both checks share one snapshot and replace the old per-request user lookup.
    @Query("""
        select u from UserSession s join s.account u
        where s.id = :sid and u.id = :uid and u.tokenVersion = :version and s.expiresAt > :now
    """)
    fun authenticatedUser(
        @Param("sid") sid: UUID, @Param("uid") uid: Long,
        @Param("version") version: Long, @Param("now") now: Instant
    ): User?

    fun existsByIdAndAccountRoleAndExpiresAtAfter(id: UUID, role: UserRole, now: Instant): Boolean

    fun findByAccountIdAndExpiresAtAfterOrderByCreatedAtDesc(uid: Long, now: Instant): List<UserSession>

    @Modifying
    @Query("delete from UserSession s where s.account.id = :uid and s.id = :sid")
    fun revoke(@Param("uid") uid: Long, @Param("sid") sid: UUID): Int

    @Modifying
    @Query("delete from UserSession s where s.account.id = :uid")
    fun revokeAll(@Param("uid") uid: Long): Int

    @Modifying
    @Query("delete from UserSession s where s.account.id = :uid and s.id <> :keep")
    fun revokeOthers(@Param("uid") uid: Long, @Param("keep") keep: UUID): Int

    @Modifying
    @Query("delete from UserSession s where s.expiresAt <= :now")
    fun expire(@Param("now") now: Instant): Int
}
