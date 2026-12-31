-- Read-only. NULL video_id flags an unparseable list. Stop and review such jobs manually.
WITH entries AS (
    SELECT j.id, j.reprocess, j.status, j.created_at,
           CASE WHEN trim(token) ~ '^[0-9]{1,18}$' THEN trim(token)::bigint END AS video_id
    FROM public.video_ai_jobs j
    LEFT JOIN LATERAL unnest(string_to_array(video_ids, ',')) token ON true
    WHERE status IN ('QUEUED', 'PROCESSING')
)
SELECT video_id, count(*) AS entries,
       array_agg(id ORDER BY reprocess DESC, (status='PROCESSING') DESC, created_at, id) AS jobs_in_priority_order
FROM entries
GROUP BY video_id
HAVING count(*) > 1 OR video_id IS NULL OR video_id <= 0
ORDER BY video_id;
