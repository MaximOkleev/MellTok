ALTER TABLE video_impressions
    ADD COLUMN reason VARCHAR(24),
    ADD COLUMN watched_at_show DOUBLE PRECISION;
