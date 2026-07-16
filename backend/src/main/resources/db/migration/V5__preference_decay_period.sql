ALTER TABLE user_preferences ADD COLUMN IF NOT EXISTS decay_period_days DOUBLE PRECISION NOT NULL DEFAULT 21;

CREATE INDEX IF NOT EXISTS idx_user_preferences_updated_at ON user_preferences(updated_at DESC);
