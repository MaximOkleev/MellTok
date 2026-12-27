package com.melltok.service

import com.melltok.model.Video
import com.melltok.repository.long
import jakarta.persistence.EntityManager
import jakarta.persistence.Tuple
import org.hibernate.jpa.HibernateHints
import org.springframework.transaction.annotation.Transactional
import java.util.PriorityQueue
import org.springframework.stereotype.Service
import kotlin.math.ln
import kotlin.math.min

data class VideoQualitySignals(
    val impressions: Long,
    val completionRate: Double,
    val repeatViewRate: Double,
    val likeRate: Double,
    val favoriteRate: Double,
    val fastSkipRate: Double,
    val reportRate: Double,
    val technicalFailureRate: Double,
    val favorites: Long,
    val reports: Long,
    val qualityScore: Double
)

@Service
class VideoQualityService(private val em: EntityManager) {
    fun scores(videos: List<Video>): Map<Long, VideoQualitySignals> {
        val ids = videos.mapNotNull { it.id }.distinct()
        if (ids.isEmpty()) return emptyMap()
        return buildMap {
            aggregate(ids) { row -> put(row.long("id"), signals(row)) }
        }
    }

    // One score implementation for the feed and dashboard. PostgreSQL streams one
    // narrow aggregate row per video. Only the ten winners are loaded as entities.
    @Transactional(readOnly = true)
    fun topIds(limit: Int): List<Long> {
        data class Candidate(val id: Long, val score: Double)
        val order = compareBy<Candidate> { it.score }.thenBy { it.id }
        val heap = PriorityQueue(order)
        aggregate(null) { row ->
            val candidate = Candidate(row.long("id"), signals(row).qualityScore)
            if (heap.size < limit || order.compare(candidate, heap.peek()) > 0) {
                heap.add(candidate)
                if (heap.size > limit) heap.remove()
            }
        }
        return heap.sortedWith(order.reversed()).map { it.id }
    }

    private fun aggregate(ids: List<Long>?, consume: (Tuple) -> Unit) {
        // Restrict each aggregate before grouping so a single page never scans
        // the complete viewing history. The dashboard uses the same query without IN.
        val requested = if (ids == null) "" else "where video_id in (:ids)"
        val condition = if (ids == null) "where" else "$requested and"
        val filter = if (ids == null) "v.status <> 'DELETED'" else "v.id in (:ids)"
        val sql = """
            select v.id, greatest(1,coalesce(i.n,v.views)) as shown,
                   coalesce(e.n,0) - v.views as repeats, coalesce(l.n,v.likes) as liked,
                   coalesce(f.n,0) as favorites, coalesce(r.n,0) as reports,
                   coalesce(p.finished,0) as finished, coalesce(p.skips,0) as skips,
                   case when v.processing_status='FAILED' then 1 else 0 end as failed
            from videos v
            left join (select video_id, count(*) as n from video_impressions $requested group by video_id) i on i.video_id=v.id
            left join (select video_id, count(*) as n from video_view_events $condition not suspicious group by video_id) e on e.video_id=v.id
            left join (select video_id, count(*) as n from video_likes $requested group by video_id) l on l.video_id=v.id
            left join (select video_id, count(*) as n from video_favorites $requested group by video_id) f on f.video_id=v.id
            left join (select video_id, count(*) as n from video_reports $condition status='OPEN' group by video_id) r on r.video_id=v.id
            left join (
                select video_id, count(*) filter (where completed) as finished,
                       count(*) filter (where max_position_sec between 1 and
                           case when coalesce(h.duration_sec, case when m.duration_sec>0 then m.duration_sec end, 60)<=15 then 1
                                when coalesce(h.duration_sec, m.duration_sec, 60)<=60 then 3 else 5 end) as skips
                from video_progress h join videos m on m.id=h.video_id
                $requested group by video_id
            ) p on p.video_id=v.id
            where $filter
        """
        val query = em.createNativeQuery(sql, Tuple::class.java)
        if (ids != null) {
            // Page reads may run outside a transaction. Consume the bounded result
            // before Spring closes the short-lived EntityManager.
            query.setParameter("ids", ids).resultList.forEach { consume(it as Tuple) }
        } else {
            query.setHint(HibernateHints.HINT_FETCH_SIZE, 1000)
            query.resultStream.use { stream -> stream.forEach { consume(it as Tuple) } }
        }
    }

    private fun signals(row: Tuple): VideoQualitySignals {
        val shown = row.long("shown")
        val favorites = row.long("favorites")
        val reports = row.long("reports")
        val signals = VideoQualitySignals(
            impressions = shown,
            completionRate = rate(row.long("finished"), shown, prior = 0.35),
            repeatViewRate = rate(row.long("repeats"), shown, prior = 0.08),
            likeRate = rate(row.long("liked"), shown, prior = 0.04),
            favoriteRate = rate(favorites, shown, prior = 0.015),
            fastSkipRate = rate(row.long("skips"), shown, prior = 0.18),
            reportRate = rate(reports, shown, prior = 0.01),
            technicalFailureRate = rate(row.long("failed"), shown, prior = 0.0),
            favorites = favorites,
            reports = reports,
            qualityScore = 0.0
        )
        return signals.copy(qualityScore = score(signals, shown))
    }

    private fun rate(events: Long, impressions: Long, prior: Double): Double {
        val priorWeight = 20.0
        return ((events.coerceAtLeast(0).toDouble() + prior * priorWeight) / (impressions + priorWeight))
            .coerceIn(0.0, 1.0)
    }

    private fun score(signals: VideoQualitySignals, impressions: Long): Double {
        val confidence = min(1.0, ln(impressions.toDouble() + 1.0) / ln(200.0))
        val raw = signals.completionRate * 0.38 +
            signals.likeRate * 0.22 +
            signals.favoriteRate * 0.18 +
            signals.repeatViewRate * 0.10 -
            signals.fastSkipRate * 0.24 -
            signals.reportRate * 0.34 -
            signals.technicalFailureRate * 0.50
        val normalized = ((raw + 0.25) / 1.15).coerceIn(0.0, 1.0)
        return (normalized * confidence * 100.0).let { kotlin.math.round(it * 10.0) / 10.0 }
    }
}
