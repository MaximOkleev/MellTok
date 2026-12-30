-- Offline V23 clone only. One atomic statement, also when invoked without psql -1.
DO $repair$
BEGIN
    IF current_database() !~ '^melltok_v23_copy_[a-z0-9_]+$'
       OR current_setting('melltok.confirm_copy', true) IS DISTINCT FROM current_database()
       OR current_schema() IS DISTINCT FROM 'public' THEN
        RAISE EXCEPTION 'Use a disposable melltok_v23_copy_* database and confirm its exact name';
    END IF;
    LOCK TABLE public.flyway_schema_history, public.video_ai_jobs IN ACCESS EXCLUSIVE MODE NOWAIT;
    IF (SELECT version FROM public.flyway_schema_history ORDER BY installed_rank DESC LIMIT 1)
          IS DISTINCT FROM '23' OR EXISTS (SELECT FROM public.flyway_schema_history WHERE NOT success)
       OR to_regclass('public.video_ai_job_items') IS NOT NULL THEN
        RAISE EXCEPTION 'Expected an intact V23 schema';
    END IF;
    IF EXISTS (
        SELECT FROM public.video_ai_jobs j
        LEFT JOIN LATERAL unnest(string_to_array(video_ids, ',')) token ON true
        WHERE status IN ('QUEUED','PROCESSING')
          AND (token IS NULL OR trim(token) !~ '^[0-9]{1,18}$' OR trim(token) ~ '^0+$')
    ) THEN
        RAISE EXCEPTION 'Invalid video id list; run inspect.sql and review the clone manually';
    END IF;

    CREATE TEMP TABLE v23_plan ON COMMIT DROP AS
    WITH ranked AS (
        SELECT id, trim(token)::bigint AS video_id,
               row_number() OVER (PARTITION BY trim(token)::bigint
                   ORDER BY reprocess DESC, (status='PROCESSING') DESC, created_at, id) AS priority,
               count(*) OVER (PARTITION BY trim(token)::bigint) AS copies
        FROM public.video_ai_jobs j CROSS JOIN LATERAL unnest(string_to_array(video_ids, ',')) token
        WHERE status IN ('QUEUED','PROCESSING')
    )
    SELECT id, string_agg(video_id::text, ',' ORDER BY video_id) FILTER (WHERE priority=1) AS retained
    FROM ranked GROUP BY id HAVING bool_or(copies > 1);

    IF EXISTS (SELECT FROM pg_temp.v23_plan) THEN
        CREATE TABLE IF NOT EXISTS public.melltok_v23_job_history (
            job_id varchar(36) PRIMARY KEY, original jsonb NOT NULL,
            retained text, recorded_at timestamptz NOT NULL DEFAULT now()
        );
        INSERT INTO public.melltok_v23_job_history(job_id,original,retained)
        SELECT j.id,to_jsonb(j),p.retained FROM public.video_ai_jobs j JOIN pg_temp.v23_plan p USING(id);

        -- Release previous unique fingerprints before assigning the new, disjoint sets.
        UPDATE public.video_ai_jobs j SET active_key=NULL FROM pg_temp.v23_plan p WHERE j.id=p.id;
        UPDATE public.video_ai_jobs j
        SET video_ids=coalesce(p.retained,j.video_ids),
            active_key=CASE WHEN p.retained IS NOT NULL THEN
                encode(sha256(convert_to((CASE WHEN j.reprocess THEN 'reprocess:' ELSE 'analyze:' END)
                    || p.retained, 'UTF8')), 'hex') END,
            status=CASE WHEN p.retained IS NULL THEN 'FAILED' ELSE 'QUEUED' END,
            error=CASE WHEN p.retained IS NULL THEN 'DUPLICATE_ACTIVE_V23' ELSE j.error END,
            lease_until=NULL, updated_at=now(),
            completed_at=CASE WHEN p.retained IS NULL THEN now() END
        FROM pg_temp.v23_plan p WHERE j.id=p.id;
    END IF;

    IF EXISTS (
        SELECT FROM public.video_ai_jobs j CROSS JOIN LATERAL unnest(string_to_array(video_ids, ',')) token
        WHERE status IN ('QUEUED','PROCESSING') GROUP BY trim(token)::bigint HAVING count(*)>1
    ) THEN
        RAISE EXCEPTION 'Active jobs still overlap';
    END IF;
    DROP TABLE pg_temp.v23_plan;
END
$repair$;
