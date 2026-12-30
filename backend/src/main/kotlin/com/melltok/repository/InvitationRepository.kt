package com.melltok.repository

import com.melltok.model.Invitation
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface InvitationRepository : JpaRepository<Invitation, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invitation i where i.codeHash = :hash")
    fun lockByHash(@Param("hash") hash: String): Invitation?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invitation i where i.id = :id")
    fun lockById(@Param("id") id: Long): Invitation?

    fun findTop200ByOrderByIdDesc(): List<Invitation>
}
