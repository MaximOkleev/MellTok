ALTER TABLE video_impressions ADD COLUMN event_id UUID;
CREATE UNIQUE INDEX uq_impression_event ON video_impressions(user_id, event_id);
