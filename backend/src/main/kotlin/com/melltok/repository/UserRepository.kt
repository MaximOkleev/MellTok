package com.melltok.repository

import com.melltok.model.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface UserRepository : JpaRepository<User, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    fun lockAccount(@Param("id") id: Long): User?

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.username = :username")
    fun lockForLogin(@Param("username") username: String): User?

    fun findByUsername(username: String): User?
    fun existsByUsername(username: String): Boolean
    fun countByRole(role: com.melltok.model.UserRole): Long
    fun findAllByOrderByCreatedAtDesc(): List<User>
    fun countByCreatedAtAfter(value: Instant): Long

    @Query(
        value = """
            select cast(created_at as date)::text as bucket, count(*) as total
            from users where created_at >= :since
            group by cast(created_at as date)
            order by cast(created_at as date)
        """,
        nativeQuery = true
    )
    fun registrationsByDay(@Param("since") since: Instant): List<DailyCountProjection>
}
