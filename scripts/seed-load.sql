-- Disposable performance dataset. Remove it with cleanup-load.sql.
INSERT INTO users(username, password_hash, role)
SELECT 'load_user_' || n, '$2a$10$invalidHashUsedOnlyForReadLoadTests000000000000000000000', 'USER'
FROM generate_series(1, 100) n
ON CONFLICT (username) DO NOTHING;

INSERT INTO videos(stored_file_name, original_file_name, caption, duration_sec, category, tags, status, processing_status)
SELECT
    'load_test_' || n || '.mp4',
    'load_test_' || n || '.mp4',
    'Нагрузочное видео ' || n,
    15 + (n % 180),
    (ARRAY['Мемы','Люди','Места','Быт','Еда','Игры','Животные','Транспорт','Спорт','Музыка'])[1 + (n % 10)],
    'load, tag-' || (n % 25),
    'ACTIVE',
    'READY'
FROM generate_series(1, 1000) n
WHERE NOT EXISTS (SELECT 1 FROM videos existing WHERE existing.stored_file_name = 'load_test_' || n || '.mp4')
ON CONFLICT DO NOTHING;

INSERT INTO video_views(user_id, video_id)
SELECT u.id, v.id
FROM users u
JOIN videos v ON v.stored_file_name LIKE 'load_test_%'
WHERE u.username LIKE 'load_user_%' AND (u.id + v.id) % 17 = 0
ON CONFLICT (user_id, video_id) DO NOTHING;

INSERT INTO video_likes(user_id, video_id)
SELECT u.id, v.id
FROM users u
JOIN videos v ON v.stored_file_name LIKE 'load_test_%'
WHERE u.username LIKE 'load_user_%' AND (u.id + v.id) % 41 = 0
ON CONFLICT (user_id, video_id) DO NOTHING;

INSERT INTO video_progress(user_id, video_id, position_sec, duration_sec, max_position_sec, completed, last_opened_at, updated_at)
SELECT u.id, v.id, 8, v.duration_sec, 8, FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM users u
JOIN videos v ON v.stored_file_name LIKE 'load_test_%'
WHERE u.username LIKE 'load_user_%' AND (u.id + v.id) % 53 = 0
ON CONFLICT (user_id, video_id) DO NOTHING;

UPDATE videos v SET
    views = (SELECT count(*) FROM video_views x WHERE x.video_id = v.id),
    likes = (SELECT count(*) FROM video_likes x WHERE x.video_id = v.id)
WHERE v.stored_file_name LIKE 'load_test_%';
