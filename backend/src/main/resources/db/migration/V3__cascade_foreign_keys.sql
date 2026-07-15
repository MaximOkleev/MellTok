DO $$
DECLARE
    table_name TEXT;
    constraint_name TEXT;
BEGIN
    FOREACH table_name IN ARRAY ARRAY[
        'video_likes', 'video_views', 'video_view_events', 'video_favorites',
        'video_progress', 'video_reports', 'hidden_videos'
    ] LOOP
        FOR constraint_name IN
            SELECT c.conname
            FROM pg_constraint c
            WHERE c.conrelid = table_name::regclass AND c.contype = 'f'
        LOOP
            EXECUTE format('ALTER TABLE %I DROP CONSTRAINT %I', table_name, constraint_name);
        END LOOP;
        EXECUTE format(
            'ALTER TABLE %I ADD CONSTRAINT %I FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE NOT VALID',
            table_name, 'fk_' || table_name || '_user'
        );
        EXECUTE format(
            'ALTER TABLE %I ADD CONSTRAINT %I FOREIGN KEY (video_id) REFERENCES videos(id) ON DELETE CASCADE NOT VALID',
            table_name, 'fk_' || table_name || '_video'
        );
    END LOOP;

    FOR constraint_name IN
        SELECT c.conname FROM pg_constraint c
        WHERE c.conrelid = 'user_preferences'::regclass AND c.contype = 'f'
    LOOP
        EXECUTE format('ALTER TABLE user_preferences DROP CONSTRAINT %I', constraint_name);
    END LOOP;
    ALTER TABLE user_preferences
        ADD CONSTRAINT fk_user_preferences_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE NOT VALID;
END $$;
