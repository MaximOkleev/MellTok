CREATE TABLE video_collections (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name VARCHAR(80) NOT NULL,
    name_key VARCHAR(240) NOT NULL,
    UNIQUE (user_id, name_key)
);

CREATE TABLE collection_items (
    id BIGSERIAL PRIMARY KEY,
    collection_id BIGINT NOT NULL REFERENCES video_collections(id) ON DELETE CASCADE,
    video_id BIGINT NOT NULL REFERENCES videos(id) ON DELETE CASCADE,
    UNIQUE (collection_id, video_id)
);
CREATE INDEX idx_collection_items_page ON collection_items(collection_id, id DESC);
CREATE INDEX idx_collection_items_video ON collection_items(video_id);
ALTER TABLE user_preferences ADD COLUMN selected BOOLEAN NOT NULL DEFAULT FALSE;
