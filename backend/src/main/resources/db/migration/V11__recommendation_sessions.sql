CREATE TABLE recommendation_deliveries (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    session_id UUID NOT NULL,
    video_id BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    page_number INTEGER NOT NULL,
    has_more BOOLEAN NOT NULL,
    delivered_at TIMESTAMPTZ NOT NULL,
    UNIQUE (user_id, session_id, video_id)
);
CREATE INDEX idx_delivery_page ON recommendation_deliveries(user_id, session_id, page_number, id);
CREATE INDEX idx_delivery_expiry ON recommendation_deliveries(delivered_at);
CREATE INDEX idx_delivery_video ON recommendation_deliveries(video_id);

-- Existing hides have already affected user_preferences. Only new hides carry reversible signals.
ALTER TABLE hidden_videos ADD COLUMN hidden_category VARCHAR(255);
ALTER TABLE hidden_videos ADD COLUMN hidden_tags TEXT;
