-- Leave existing accounts and in-flight recommendation pages intact.
ALTER TABLE users ADD COLUMN preferences_reset_at TIMESTAMPTZ;
ALTER TABLE recommendation_deliveries ADD COLUMN reason VARCHAR(24);
