package com.tgfeed.repository

import com.tgfeed.model.User
import org.springframework.data.jpa.repository.JpaRepository

interface UserRepository : JpaRepository<User, Long> {
    fun findByUsername(username: String): User?
    fun existsByUsername(username: String): Boolean
    fun findAllByOrderByCreatedAtDesc(): List<User>
}