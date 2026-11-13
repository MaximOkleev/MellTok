package com.melltok.repository

import com.melltok.model.AdminGuard
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface AdminGuardRepository : JpaRepository<AdminGuard, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from AdminGuard g where g.id = 1")
    fun lockGuard(): AdminGuard?
}
