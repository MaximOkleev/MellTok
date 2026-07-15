CREATE TABLE users (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE videos (
    id BIGSERIAL PRIMARY KEY,
    telegram_message_id BIGINT UNIQUE,
    stored_file_name VARCHAR(255) NOT NULL,
    preview_file_name VARCHAR(255),
    original_file_name VARCHAR(255),
    source_chat_id VARCHAR(255),
    source_message_url VARCHAR(1000),
    size_bytes BIGINT,
    duration_sec INTEGER,
    file_hash VARCHAR(64) UNIQUE,
    caption TEXT,
    views BIGINT NOT NULL DEFAULT 0,
    likes BIGINT NOT NULL DEFAULT 0,
    category VARCHAR(50),
    tags TEXT,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    processing_status VARCHAR(20) NOT NULL DEFAULT 'READY',
    category_source VARCHAR(20) NOT NULL DEFAULT 'IMPORT',
    tags_source VARCHAR(20) NOT NULL DEFAULT 'IMPORT',
    ai_confidence DOUBLE PRECISION,
    last_processing_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE video_likes (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    video_id BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_video_likes_user_video UNIQUE (user_id, video_id)
);

CREATE TABLE video_views (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    video_id BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_video_views_user_video UNIQUE (user_id, video_id)
);

CREATE TABLE video_view_events (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    video_id BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    watched_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE video_favorites (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    video_id BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_video_favorites_user_video UNIQUE (user_id, video_id)
);

CREATE TABLE video_progress (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    video_id BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    position_sec INTEGER NOT NULL DEFAULT 0,
    duration_sec INTEGER,
    max_position_sec INTEGER NOT NULL DEFAULT 0,
    completed BOOLEAN NOT NULL DEFAULT FALSE,
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    last_opened_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    rewarded_25 BOOLEAN NOT NULL DEFAULT FALSE,
    rewarded_50 BOOLEAN NOT NULL DEFAULT FALSE,
    rewarded_90 BOOLEAN NOT NULL DEFAULT FALSE,
    quick_exit_penalized BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_video_progress_user_video UNIQUE (user_id, video_id)
);

CREATE TABLE video_reports (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    video_id BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    reason VARCHAR(200) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'OPEN',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMPTZ,
    resolution VARCHAR(500)
);

CREATE UNIQUE INDEX uq_video_reports_open ON video_reports(user_id, video_id) WHERE status = 'OPEN';

CREATE TABLE user_preferences (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    type VARCHAR(20) NOT NULL,
    value VARCHAR(100) NOT NULL,
    score INTEGER NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_user_preferences UNIQUE (user_id, type, value)
);

CREATE TABLE hidden_videos (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    video_id BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_hidden_videos_user_video UNIQUE (user_id, video_id)
);

CREATE TABLE import_runs (
    id BIGSERIAL PRIMARY KEY,
    mode VARCHAR(30) NOT NULL,
    downloaded INTEGER NOT NULL DEFAULT 0,
    registered INTEGER NOT NULL DEFAULT 0,
    skipped INTEGER NOT NULL DEFAULT 0,
    errors INTEGER NOT NULL DEFAULT 0,
    previewed INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_videos_created_at ON videos(created_at DESC);
CREATE INDEX idx_videos_category ON videos(category);
CREATE INDEX idx_videos_status ON videos(status);
CREATE INDEX idx_videos_processing_status ON videos(processing_status);
CREATE INDEX idx_video_likes_user ON video_likes(user_id);
CREATE INDEX idx_video_likes_video ON video_likes(video_id);
CREATE INDEX idx_video_views_user ON video_views(user_id);
CREATE INDEX idx_video_progress_user ON video_progress(user_id);
CREATE INDEX idx_video_progress_updated ON video_progress(updated_at DESC);
CREATE INDEX idx_video_reports_status ON video_reports(status);
CREATE INDEX idx_user_preferences_user ON user_preferences(user_id);
CREATE INDEX idx_hidden_videos_user ON hidden_videos(user_id);
CREATE INDEX idx_view_events_watched_at ON video_view_events(watched_at DESC);
CREATE INDEX idx_import_runs_created ON import_runs(created_at DESC);
