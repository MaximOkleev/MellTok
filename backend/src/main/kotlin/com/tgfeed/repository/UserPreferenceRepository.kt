package com.tgfeed.repository

import com.tgfeed.model.UserPreference
import com.tgfeed.model.PreferenceType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface UserPreferenceRepository : JpaRepository<UserPreference, Long> {
    fun findByUserIdAndTypeAndValueIgnoreCase(userId: Long, type: PreferenceType, value: String): UserPreference?
    fun findAllByUserIdOrderByScoreDesc(userId: Long): List<UserPreference>
    fun deleteAllByUserId(userId: Long)

    @Query(
        """
        select p
        from UserPreference p
        where p.userId = :userId and p.score > 0 and p.type = :type
        order by p.score desc
        """
    )
    fun findPositiveByType(
        @Param("userId") userId: Long,
        @Param("type") type: PreferenceType
    ): List<UserPreference>

    @Query(
        """
        select p
        from UserPreference p
        where p.userId = :userId and p.score < 0
        order by p.score asc
        """
    )
    fun findNegativePreferencesByUserId(@Param("userId") userId: Long): List<UserPreference>

    @Modifying
    @Query("update UserPreference p set p.score = case when p.score > 0 then p.score - 1 when p.score < 0 then p.score + 1 else 0 end, p.updatedAt = :now where p.score <> 0")
    fun decayScores(@Param("now") now: Instant): Int
}
