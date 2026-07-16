package com.tgfeed.repository

import com.tgfeed.model.UserPreference
import com.tgfeed.model.PreferenceType
import org.springframework.data.jpa.repository.JpaRepository

interface UserPreferenceRepository : JpaRepository<UserPreference, Long> {
    fun findByUserIdAndTypeAndValueIgnoreCase(userId: Long, type: PreferenceType, value: String): UserPreference?
    fun findAllByUserIdOrderByScoreDesc(userId: Long): List<UserPreference>
    fun findAllByUserIdAndType(userId: Long, type: PreferenceType): List<UserPreference>
    fun deleteAllByUserId(userId: Long)
}
