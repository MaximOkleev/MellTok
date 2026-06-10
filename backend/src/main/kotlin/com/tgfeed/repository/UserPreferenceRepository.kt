package com.tgfeed.repository

import com.tgfeed.model.UserPreference
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface UserPreferenceRepository : JpaRepository<UserPreference, Long> {
    fun findByUserIdAndCategoryIgnoreCase(userId: Long, category: String): UserPreference?

    @Query(
        """
        select p.category
        from UserPreference p
        where p.userId = :userId and p.score > 0 and p.category not like 'tag:%'
        order by p.score desc
        """
    )
    fun findTopCategoriesByUserId(@Param("userId") userId: Long): List<String>

    @Query(
        """
        select p.category
        from UserPreference p
        where p.userId = :userId and p.score < 0
        order by p.score asc
        """
    )
    fun findNegativePreferencesByUserId(@Param("userId") userId: Long): List<String>
}
