-- The existing unique progress key starts with user_id. Feed quality is keyed by video_id.
CREATE INDEX idx_progress_video ON video_progress (video_id);
CREATE INDEX idx_events_clean_video ON video_view_events (video_id) WHERE NOT suspicious;
CREATE INDEX idx_events_clean_session ON video_view_events (user_id, watched_at, id) WHERE NOT suspicious;
-- Read the latest likes in order and look up only those videos the viewer can see.
CREATE INDEX idx_likes_recent ON video_likes (user_id, created_at DESC, id DESC) INCLUDE (video_id);

-- Complete tag membership without introducing a second source of metadata.
CREATE INDEX idx_video_tag_tokens ON videos USING gin
    (regexp_split_to_array(lower(trim(coalesce(tags,''))), '[[:space:]]*,[[:space:]]*'));
CREATE INDEX idx_video_interest_category ON videos (lower(trim(coalesce(category,''))));
CREATE INDEX idx_video_recent ON videos (status, processing_status, created_at DESC, id DESC);
