CREATE TABLE user_sessions (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_session_expiry CHECK (expires_at > created_at)
);
CREATE INDEX idx_user_sessions_user_created ON user_sessions (user_id, created_at DESC);
CREATE INDEX idx_user_sessions_expiry ON user_sessions (expires_at);
