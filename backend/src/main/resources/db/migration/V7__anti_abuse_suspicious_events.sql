ALTER TABLE video_view_events
    ADD COLUMN IF NOT EXISTS suspicious BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX IF NOT EXISTS idx_view_events_suspicious ON video_view_events(suspicious);
