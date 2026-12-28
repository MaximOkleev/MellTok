-- Read-only. Attribute at most one outcome per user/video to the last eligible
-- impression in a 30-minute window. Leave the last half hour to mature.
WITH exposures AS (
    SELECT user_id, video_id, surface, shown_at, algorithm_version, outcome, reason,
           least(shown_at + interval '30 minutes',
                 lead(shown_at) OVER (PARTITION BY user_id, video_id ORDER BY shown_at, id)) AS until_at
    FROM video_impressions
    WHERE user_id IS NOT NULL AND shown_at >= now() - interval '30 days'
), outcomes AS (
    SELECT e.shown_at, e.video_id, v.category, coalesce(e.algorithm_version, 'legacy') AS version,
           e.outcome, e.reason,
           EXISTS (SELECT 1 FROM video_view_events w
                   WHERE w.user_id = e.user_id AND w.video_id = e.video_id AND NOT w.suspicious
                     AND w.watched_at >= e.shown_at AND w.watched_at < e.until_at) AS viewed,
           CASE WHEN e.algorithm_version IS NULL THEN p.completed_at >= e.shown_at AND p.completed_at < e.until_at
                ELSE e.outcome = 'complete' END AS finished,
           l.created_at >= e.shown_at AND l.created_at < e.until_at AS liked
    FROM exposures e
    LEFT JOIN videos v ON v.id = e.video_id
    LEFT JOIN video_progress p ON p.user_id = e.user_id AND p.video_id = e.video_id
    LEFT JOIN video_likes l ON l.user_id = e.user_id AND l.video_id = e.video_id
    WHERE e.surface = 'recommended' AND e.shown_at < now() - interval '30 minutes'
)
SELECT (shown_at AT TIME ZONE 'UTC')::date AS day_utc, version, reason, count(*) AS impressions,
       CASE WHEN version <> 'legacy' THEN count(*) FILTER (WHERE outcome='skip') END AS fast_skips,
       count(*) FILTER (WHERE finished) AS completions,
       count(DISTINCT video_id) AS clips, count(DISTINCT lower(trim(category))) AS categories,
       round(100.0 * count(*) FILTER (WHERE viewed) / count(*), 1) AS view_pct,
       round(100.0 * count(*) FILTER (WHERE finished) / count(*), 1) AS completion_pct,
       round(100.0 * count(*) FILTER (WHERE liked) / count(*), 1) AS like_pct
FROM outcomes GROUP BY 1, 2, 3 ORDER BY 1, 2, 3;
