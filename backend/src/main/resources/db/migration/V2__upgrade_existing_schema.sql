ALTER TABLE videos ADD COLUMN IF NOT EXISTS source_message_url VARCHAR(1000);
ALTER TABLE videos ADD COLUMN IF NOT EXISTS file_hash VARCHAR(64);
ALTER TABLE videos ADD COLUMN IF NOT EXISTS status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE';
ALTER TABLE videos ADD COLUMN IF NOT EXISTS processing_status VARCHAR(20) NOT NULL DEFAULT 'READY';
ALTER TABLE videos ADD COLUMN IF NOT EXISTS category_source VARCHAR(20) NOT NULL DEFAULT 'IMPORT';
ALTER TABLE videos ADD COLUMN IF NOT EXISTS tags_source VARCHAR(20) NOT NULL DEFAULT 'IMPORT';
ALTER TABLE videos ADD COLUMN IF NOT EXISTS ai_confidence DOUBLE PRECISION;
ALTER TABLE videos ADD COLUMN IF NOT EXISTS last_processing_error TEXT;
ALTER TABLE videos ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP;
CREATE UNIQUE INDEX IF NOT EXISTS uq_videos_file_hash ON videos(file_hash) WHERE file_hash IS NOT NULL;

ALTER TABLE video_progress ADD COLUMN IF NOT EXISTS max_position_sec INTEGER NOT NULL DEFAULT 0;
UPDATE video_progress SET max_position_sec = GREATEST(max_position_sec, position_sec);
ALTER TABLE video_progress ADD COLUMN IF NOT EXISTS started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE video_progress ADD COLUMN IF NOT EXISTS completed_at TIMESTAMPTZ;
ALTER TABLE video_progress ADD COLUMN IF NOT EXISTS last_opened_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE video_progress ADD COLUMN IF NOT EXISTS rewarded_25 BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE video_progress ADD COLUMN IF NOT EXISTS rewarded_50 BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE video_progress ADD COLUMN IF NOT EXISTS rewarded_90 BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE video_progress ADD COLUMN IF NOT EXISTS quick_exit_penalized BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE video_progress SET completed_at = updated_at WHERE completed = TRUE AND completed_at IS NULL;

ALTER TABLE video_reports ADD COLUMN IF NOT EXISTS resolved_at TIMESTAMPTZ;
ALTER TABLE video_reports ADD COLUMN IF NOT EXISTS resolution VARCHAR(500);
CREATE UNIQUE INDEX IF NOT EXISTS uq_video_reports_open ON video_reports(user_id, video_id) WHERE status = 'OPEN';

ALTER TABLE user_preferences ADD COLUMN IF NOT EXISTS type VARCHAR(20);
ALTER TABLE user_preferences ADD COLUMN IF NOT EXISTS value VARCHAR(100);

DO $$
DECLARE
    r RECORD;
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_name = 'user_preferences' AND column_name = 'category'
    ) THEN
        EXECUTE 'UPDATE user_preferences SET type = CASE WHEN category LIKE ''tag:%'' THEN ''TAG'' ELSE ''CATEGORY'' END WHERE type IS NULL';
        EXECUTE 'UPDATE user_preferences SET value = CASE WHEN category LIKE ''tag:%'' THEN substring(category from 5) ELSE category END WHERE value IS NULL';
        FOR r IN SELECT conname FROM pg_constraint WHERE conrelid = 'user_preferences'::regclass AND contype = 'u' LOOP
            EXECUTE format('ALTER TABLE user_preferences DROP CONSTRAINT IF EXISTS %I', r.conname);
        END LOOP;
        EXECUTE 'ALTER TABLE user_preferences DROP COLUMN category';
    END IF;
END $$;

UPDATE user_preferences SET type = 'CATEGORY' WHERE type IS NULL;
UPDATE user_preferences SET value = 'unknown' WHERE value IS NULL;
ALTER TABLE user_preferences ALTER COLUMN type SET NOT NULL;
ALTER TABLE user_preferences ALTER COLUMN value SET NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_user_preferences ON user_preferences(user_id, type, value);

CREATE TABLE IF NOT EXISTS hidden_videos (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    video_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_hidden_videos_user_video UNIQUE (user_id, video_id)
);

CREATE TABLE IF NOT EXISTS video_view_events (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    video_id BIGINT NOT NULL,
    watched_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS import_runs (
    id BIGSERIAL PRIMARY KEY,
    mode VARCHAR(30) NOT NULL,
    downloaded INTEGER NOT NULL DEFAULT 0,
    registered INTEGER NOT NULL DEFAULT 0,
    skipped INTEGER NOT NULL DEFAULT 0,
    errors INTEGER NOT NULL DEFAULT 0,
    previewed INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_videos_created_at ON videos(created_at DESC);
CREATE INDEX IF NOT EXISTS idx_videos_category ON videos(category);
CREATE INDEX IF NOT EXISTS idx_videos_status ON videos(status);
CREATE INDEX IF NOT EXISTS idx_videos_processing_status ON videos(processing_status);
CREATE INDEX IF NOT EXISTS idx_video_likes_user ON video_likes(user_id);
CREATE INDEX IF NOT EXISTS idx_video_likes_video ON video_likes(video_id);
CREATE INDEX IF NOT EXISTS idx_video_views_user ON video_views(user_id);
CREATE INDEX IF NOT EXISTS idx_video_progress_user ON video_progress(user_id);
CREATE INDEX IF NOT EXISTS idx_video_progress_updated ON video_progress(updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_video_reports_status ON video_reports(status);
CREATE INDEX IF NOT EXISTS idx_user_preferences_user ON user_preferences(user_id);
CREATE INDEX IF NOT EXISTS idx_hidden_videos_user ON hidden_videos(user_id);
CREATE INDEX IF NOT EXISTS idx_view_events_watched_at ON video_view_events(watched_at DESC);
CREATE INDEX IF NOT EXISTS idx_import_runs_created ON import_runs(created_at DESC);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_hidden_video_user') THEN
        ALTER TABLE hidden_videos ADD CONSTRAINT fk_hidden_video_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE NOT VALID;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_hidden_video_video') THEN
        ALTER TABLE hidden_videos ADD CONSTRAINT fk_hidden_video_video FOREIGN KEY (video_id) REFERENCES videos(id) ON DELETE CASCADE NOT VALID;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_view_event_user') THEN
        ALTER TABLE video_view_events ADD CONSTRAINT fk_view_event_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE NOT VALID;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_view_event_video') THEN
        ALTER TABLE video_view_events ADD CONSTRAINT fk_view_event_video FOREIGN KEY (video_id) REFERENCES videos(id) ON DELETE CASCADE NOT VALID;
    END IF;
END $$;
