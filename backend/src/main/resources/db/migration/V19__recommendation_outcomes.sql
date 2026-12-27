ALTER TABLE video_impressions ADD COLUMN algorithm_version VARCHAR(24);
ALTER TABLE video_impressions ADD COLUMN outcome VARCHAR(12)
    CHECK (outcome IN ('skip', 'watch', 'complete'));
CREATE INDEX idx_impression_attribution ON video_impressions(user_id, video_id, shown_at DESC, id DESC);
