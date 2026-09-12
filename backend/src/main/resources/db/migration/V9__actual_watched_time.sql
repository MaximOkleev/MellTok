ALTER TABLE video_progress ADD COLUMN IF NOT EXISTS watched_sec DOUBLE PRECISION;

ALTER TABLE video_progress DROP CONSTRAINT IF EXISTS chk_video_progress_watched_sec;
ALTER TABLE video_progress ADD CONSTRAINT chk_video_progress_watched_sec
    CHECK (watched_sec IS NULL OR watched_sec >= 0);
