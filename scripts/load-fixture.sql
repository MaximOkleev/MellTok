-- Only run in a newly migrated disposable database, never on a user catalog.
\set ON_ERROR_STOP on
DO $guard$
BEGIN
 IF NOT (current_database() = 'melltok' AND current_user = 'melltok'
   AND current_setting('application_name') = 'melltok_load_fixture'
   AND (SELECT count(*) FROM users) = 1
   AND EXISTS(SELECT FROM users WHERE username = 'smoke-admin' AND id = 1)
   AND NOT EXISTS(SELECT FROM videos))
 THEN RAISE EXCEPTION 'Expected an empty, isolated load test database'; END IF;
END $guard$;
CREATE EXTENSION pg_stat_statements;
BEGIN;
INSERT INTO users (username, password_hash, role, created_at)
SELECT 'fixture_' || n, 'disabled', 'USER', now() - (1+n%60)*interval '1 day'
FROM generate_series(1,100) n;

-- Deliberate ties, whitespace, Cyrillic, partial tokens and wildcard literals.
INSERT INTO videos(stored_file_name, original_file_name, caption, duration_sec, category, tags,
                   shuffle_key, created_at, ai_confidence,views,likes)
SELECT 'load_'||n||'.mp4','load_'||n||'.mp4', 'load video '||n, 15 + n%180,
       (ARRAY['Игры','Быт','Еда','Животные','Спорт','Люди','Мемы','Места','Музыка','Транспорт'])[1+n%10],
       (ARRAY['load, Спорт ,тест','load,киберспорт','тег_1%,load','load,тегA1z','load,еда',
              'игры, load','животные,load','load,мемы','места, load','музыка,load'])[1+n%10],
       ((n::bigint*7919)%100003)/100003.0,
       date_trunc('hour',now()) - (n%30)*interval '1 day', 0.9,
       3+(n%7=0)::int,(n%3=0)::int+(n%29=0)::int
FROM generate_series(1, :size) n;
INSERT INTO video_views(user_id,video_id,created_at)
SELECT 2+(v.id+s*19)%100, v.id, now()-interval '30 min'-(v.id%40)*interval '1 day'
FROM videos v CROSS JOIN generate_series(1,3) s
UNION ALL SELECT 1,id, now()-interval '30 min'-(id%40)*interval '1 day' FROM videos WHERE id%7=0;
INSERT INTO video_view_events(user_id,video_id,watched_at,suspicious)
SELECT user_id,video_id,created_at, id%101=0 FROM video_views;
INSERT INTO video_progress(user_id,video_id,position_sec,duration_sec,max_position_sec,completed,
                           last_opened_at,updated_at,watched_sec,quick_exit_penalized)
SELECT e.user_id,v.id,coalesce(p.x,0),v.duration_sec,p.x,v.id%5=0,e.created_at,e.created_at,
       CASE WHEN v.id%11<>0 THEN p.x END, v.id%13=0
FROM video_views e JOIN videos v ON v.id=e.video_id
CROSS JOIN LATERAL (SELECT CASE WHEN v.id%5=0 THEN v.duration_sec WHEN v.id%13=0 THEN 1 ELSE 8 END x) p
WHERE e.user_id=1 OR e.id%3=0;
INSERT INTO video_likes(user_id,video_id)
SELECT 2+id%100,id FROM videos WHERE id%3=0
UNION ALL SELECT 1,id FROM videos WHERE id%29=0;
INSERT INTO video_favorites(user_id,video_id)
SELECT 2+id%100,id FROM videos WHERE id%8=0
UNION ALL SELECT 1,id FROM videos WHERE id%17=0;
INSERT INTO video_reports(user_id,video_id,reason)
SELECT 2+id%100,id,'fixture' FROM videos WHERE id%53=0;
INSERT INTO video_impressions(user_id,video_id,shown_at)
SELECT user_id,video_id,created_at FROM video_views WHERE user_id=1;
COMMIT;
VACUUM ANALYZE;
