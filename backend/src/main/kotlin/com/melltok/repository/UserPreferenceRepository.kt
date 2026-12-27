package com.melltok.repository

import com.melltok.model.UserPreference
import com.melltok.model.PreferenceType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface UserPreferenceRepository : JpaRepository<UserPreference, Long> {
    fun findByUserIdAndTypeAndValueIgnoreCase(userId: Long, type: PreferenceType, value: String): UserPreference?
    fun findAllByUserIdOrderByScoreDesc(userId: Long): List<UserPreference>
    fun findAllByUserIdAndType(userId: Long, type: PreferenceType): List<UserPreference>
    fun deleteAllByUserId(userId: Long)

    @Modifying
    @Query("delete from UserPreference p where p.userId = :userId and p.selected = false")
    fun deleteLearned(@Param("userId") userId: Long)
}
