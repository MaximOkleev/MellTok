CREATE TABLE IF NOT EXISTS video_impressions (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT REFERENCES users(id) ON DELETE CASCADE,
    video_id BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    surface VARCHAR(40) NOT NULL DEFAULT 'feed',
    shown_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_video_impressions_user ON video_impressions(user_id);
CREATE INDEX IF NOT EXISTS idx_video_impressions_video ON video_impressions(video_id);
CREATE INDEX IF NOT EXISTS idx_video_impressions_shown_at ON video_impressions(shown_at DESC);

CREATE TABLE IF NOT EXISTS search_query_events (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT REFERENCES users(id) ON DELETE CASCADE,
    query VARCHAR(255) NOT NULL,
    category VARCHAR(50),
    tag VARCHAR(50),
    result_count INTEGER NOT NULL DEFAULT 0,
    searched_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_search_query_events_user ON search_query_events(user_id);
CREATE INDEX IF NOT EXISTS idx_search_query_events_query ON search_query_events(query);
CREATE INDEX IF NOT EXISTS idx_search_query_events_searched_at ON search_query_events(searched_at DESC);
