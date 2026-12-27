package com.melltok.repository

import com.melltok.dto.CategoryAnalyticsDto
import com.melltok.dto.CategoryWatchTimeDto
import com.melltok.dto.CohortRetentionDto
import com.melltok.dto.RecommendationQualityDto
import com.melltok.dto.SessionStatsDto
import jakarta.persistence.EntityManager
import jakarta.persistence.Tuple
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.Temporal
import java.time.temporal.ChronoUnit.DAYS
import kotlin.math.roundToLong

internal fun percent(part: Long, total: Long): Double =
    if (total <= 0) 0.0 else (part * 1000.0 / total).roundToLong() / 10.0

internal fun Tuple.long(key: String) = (get(key) as Number).toLong()
internal fun Tuple.double(key: String) = (get(key) as Number).toDouble()

data class Retention(val rates: List<Double>, val cohorts: List<CohortRetentionDto>)

@Repository
class AnalyticsRepository(private val em: EntityManager) {
    private fun rows(sql: String, vararg times: Pair<String, Temporal>): List<Tuple> {
        val query = em.createNativeQuery(sql, Tuple::class.java)
        times.forEach { (key, time) -> query.setParameter(key, time) }
        return query.resultList.map { it as Tuple }
    }

    // Do not join all four one-to-many relations together: it multiplies counts and
    // weights popular videos more heavily than others in the average rating.
    fun categories(): List<CategoryAnalyticsDto> = rows("""
        select c.*, coalesce(w.watched, 0) as watched from (
            select coalesce(nullif(trim(v.category), ''), 'Без категории') as category_name,
                   count(*) as videos, sum(v.views) as views, sum(v.likes) as likes,
                   sum(coalesce(f.n, 0)) as favorites, sum(coalesce(r.n, 0)) as reports,
                   avg(v.views + 3*v.likes + 5*coalesce(f.n, 0) - 10*coalesce(r.n, 0)) as rating
            from videos v
            left join (select video_id, count(*) as n from video_favorites group by video_id) f on f.video_id=v.id
            left join (select video_id, count(*) as n from video_reports where status='OPEN' group by video_id) r on r.video_id=v.id
            where v.status <> 'DELETED'
            group by coalesce(nullif(trim(v.category), ''), 'Без категории')
        ) c left join (
            select coalesce(nullif(trim(v.category), ''), 'Без категории') as category_name,
                   avg(case when coalesce(p.duration_sec,v.duration_sec)>0 then
                       least(100, greatest(0, floor(coalesce(p.watched_sec,cast(p.max_position_sec as double precision))
                           / coalesce(p.duration_sec,v.duration_sec) * 100))) end) as watched
            from video_progress p join videos v on v.id=p.video_id
            where v.status <> 'DELETED'
            group by coalesce(nullif(trim(v.category), ''), 'Без категории')
        ) w on w.category_name=c.category_name
        order by c.videos desc, c.category_name
    """).map {
        CategoryAnalyticsDto(it.get("category_name") as String, it.long("videos"), it.long("views"), it.long("likes"),
            it.long("favorites"), it.long("reports"), it.double("rating"), it.double("watched"))
    }

    fun catalog(now: Instant): Tuple = rows("""
        select count(*) filter (where status <> 'DELETED') as videos,
               count(*) filter (where created_at > :dayAgo) as today,
               count(*) filter (where created_at > :weekAgo) as week_count,
               coalesce(avg(duration_sec) filter (where status <> 'DELETED'),0) as duration_avg,
               coalesce(avg(likes) filter (where status <> 'DELETED'),0) as likes_avg,
               count(*) filter (where status <> 'DELETED' and preview_file_name is null) as no_preview,
               count(*) filter (where status <> 'DELETED' and duration_sec is null) as no_duration,
               count(*) filter (where status <> 'DELETED' and nullif(trim(category),'') is null) as no_category,
               count(*) filter (where status <> 'DELETED' and nullif(trim(tags),'') is null) as no_tags,
               count(*) filter (where status='QUARANTINED') as quarantined,
               count(*) filter (where status <> 'DELETED' and processing_status='FAILED') as failed
        from videos
    """, "dayAgo" to now.minus(1,DAYS), "weekAgo" to now.minus(7,DAYS)).single()

    fun progress(): Tuple = rows("""
        select count(*) as total,
               count(*) filter (where completed) as completed,
               count(*) filter (where quick_exit_penalized) as quick_exits,
               coalesce(avg(100.0 * max_position_sec / nullif(duration_sec,0)),0) as progress_avg,
               count(*) filter (where max_position_sec=1) as first1,
               count(*) filter (where max_position_sec between 1 and 3) as first3,
               count(*) filter (where max_position_sec between 1 and 5) as first5,
               count(*) filter (where watched>0) as started,
               count(*) filter (where fraction>=0.25) as watched25,
               count(*) filter (where fraction>=0.5) as watched50,
               count(*) filter (where fraction>=0.9) as watched90
        from (
            select max_position_sec,duration_sec,completed,quick_exit_penalized,
                   coalesce(watched_sec,cast(max_position_sec as double precision)) as watched,
                   case when duration_sec>0 then coalesce(watched_sec,cast(max_position_sec as double precision))/duration_sec end as fraction
            from video_progress
        ) p
    """).single()

    fun conversions(now: Instant): Tuple = rows("""
        select (select count(*) from users) as total_users,
               (select count(*) from video_views) as total_views,
               (select count(*) from video_likes) as likes,
               (select count(*) from video_favorites) as favorites,
               (select count(distinct user_id) from video_likes) as liked,
               (select count(distinct user_id) from video_favorites) as favorited,
               (select count(*) from video_reports where status='OPEN') as reports,
               (select count(*) from video_impressions where shown_at>:monthAgo) as shown,
               (select count(*) from search_query_events where searched_at>:monthAgo) as searches,
               (select count(*) from search_query_events where searched_at>:monthAgo and result_count=0) as empty_searches,
               count(*) as monthly_views, count(distinct user_id) as mau,
               count(distinct user_id) filter (where watched_at>=:weekAgo) as wau,
               count(distinct user_id) filter (where watched_at>=:dayAgo) as dau
        from video_view_events where not suspicious and watched_at>=:monthAgo
    """, "monthAgo" to now.minus(30,DAYS), "weekAgo" to now.minus(7,DAYS), "dayAgo" to now.minus(1,DAYS)).single()

    fun watchTime(): List<CategoryWatchTimeDto> = rows("""
        select coalesce(nullif(trim(v.category), ''), 'Без категории') as category_name,
               sum(floor(coalesce(p.watched_sec,p.max_position_sec))) as seconds_sum, count(*) as n
        from video_progress p left join videos v on p.video_id=v.id and v.status <> 'DELETED'
        group by coalesce(nullif(trim(v.category), ''), 'Без категории')
        order by seconds_sum desc, category_name limit 10
    """).map {
        val seconds = it.long("seconds_sum")
        CategoryWatchTimeDto(it.get("category_name") as String, seconds.toDouble() / it.long("n"), seconds)
    }

    fun recommendations(now: Instant): RecommendationQualityDto {
        val groups = rows("""
            select recent, coalesce(sum(l.n),0) as liked, coalesce(sum(p.n),0) as total,
                   coalesce(sum(p.finished),0) as finished
            from (select id, created_at>=:weekAgo as recent from users) u
            left join (select user_id, count(*) as n from video_likes group by user_id) l on l.user_id=u.id
            left join (select user_id, count(*) as n, count(*) filter (where completed) as finished
                       from video_progress group by user_id) p on p.user_id=u.id
            group by recent
        """, "weekAgo" to now.minus(7,DAYS)).associateBy { it.get("recent") as Boolean }
        fun rate(recent: Boolean, column: String) = groups[recent]?.let { percent(it.long(column), it.long("total")) } ?: 0.0
        return RecommendationQualityDto(rate(true,"liked"), rate(false,"liked"), rate(true,"finished"), rate(false,"finished"))
    }

    // Previous session boundaries used Duration.toMinutes() > 30, i.e. a gap of at least 31 minutes.
    fun sessions(): SessionStatsDto {
        val row = rows("""
            with events as (
                select user_id, id, watched_at,
                       lag(watched_at) over (partition by user_id order by watched_at,id) as prev
                from video_view_events where not suspicious
            ), numbered as (
                select user_id, watched_at,
                       sum(case when prev is null or watched_at >= prev + interval '31' minute then 1 else 0 end)
                       over (partition by user_id order by watched_at,id) as session_no
                from events
            ), lengths as (
                select count(*) as n, floor(extract(epoch from (max(watched_at)-min(watched_at)))) as seconds_spent
                from numbered group by user_id,session_no
            )
            select count(*) as sessions, coalesce(avg(seconds_spent),0) as duration_avg, coalesce(avg(n),0) as videos_avg
            from lengths
        """).single()
        return SessionStatsDto(row.long("sessions"), row.double("duration_avg"), row.double("videos_avg"))
    }

    // Retention uses UTC calendar dates, but eligibility depends on elapsed 24h periods.
    // Older cohorts contribute to overall D1/D7/D30 only and share a single aggregate row.
    fun retention(now: Instant): Retention {
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()
        val days = listOf(1,7,30)
        val rows = rows("""
            select case when signup >= cast(:monthAgo as date) then signup end as cohort,
                   count(*) as registrations,
                   ${days.joinToString(",") { d -> """
                       count(*) filter (where created_at <= :d$d) as eligible$d,
                       count(*) filter (where created_at <= :d$d and seen$d=1) as retained$d,
                       sum(seen$d) as visits$d
                   """ }}
            from (
                select u.id, u.created_at, cast(u.created_at at time zone 'UTC' as date) as signup,
                       ${days.joinToString(",") { d -> """
                           max(case when cast(e.watched_at at time zone 'UTC' as date)
                               = cast(u.created_at at time zone 'UTC' as date) + $d then 1 else 0 end) as seen$d
                       """ }}
                from users u left join video_view_events e on e.user_id=u.id and not e.suspicious
                group by u.id,u.created_at
            ) activity
            group by cohort order by cohort
        """, "monthAgo" to today.minusDays(30),
            *days.map { "d$it" to now.minus(it.toLong(),DAYS) }.toTypedArray())
        val rates = days.map { day -> percent(rows.sumOf { it.long("retained$day") }, rows.sumOf { it.long("eligible$day") }) }
        val cohorts = rows.mapNotNull { row ->
            val date = row.get("cohort")?.toString()?.let(java.time.LocalDate::parse) ?: return@mapNotNull null
            val registrations = row.long("registrations")
            fun at(day: Int) = if (date.plusDays(day.toLong()) > today) 0.0 else percent(row.long("visits$day"), registrations)
            CohortRetentionDto(date.toString(), registrations, at(1), at(7), at(30))
        }.takeLast(12)
        return Retention(rates, cohorts)
    }
}
