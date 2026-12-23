-- Each row receives an independent key, including videos imported before this migration.
ALTER TABLE videos ADD COLUMN shuffle_key DOUBLE PRECISION NOT NULL DEFAULT random();
CREATE INDEX idx_videos_shuffle ON videos (status, processing_status, shuffle_key, id);
CREATE INDEX idx_favorites_page ON video_favorites (user_id, created_at DESC, video_id DESC);
CREATE INDEX idx_history_page ON video_views (user_id, created_at DESC, video_id DESC);
CREATE INDEX idx_continue_page ON video_progress (user_id, last_opened_at DESC, video_id DESC)
    WHERE NOT completed AND position_sec >= 5;
CREATE INDEX idx_favorites_video ON video_favorites (video_id);
CREATE INDEX idx_reports_video_status ON video_reports (video_id, status);
