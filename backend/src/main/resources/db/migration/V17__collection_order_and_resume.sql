-- Keep existing page cursors valid and never recycle a position after a removal.
ALTER TABLE collection_items ADD COLUMN sort_position BIGINT,
    ADD COLUMN resume_point BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE collection_items SET sort_position = id;

-- A swap updates two rows in one transaction. Only the final order must be unique.
ALTER TABLE collection_items ALTER COLUMN sort_position SET NOT NULL,
    -- Older clients and restore checks insert just collection_id and video_id.
    ALTER COLUMN sort_position SET DEFAULT nextval('collection_items_id_seq'),
    ADD CONSTRAINT uq_collection_position UNIQUE (collection_id, sort_position) DEFERRABLE INITIALLY DEFERRED;
CREATE UNIQUE INDEX uq_collection_resume ON collection_items (collection_id) WHERE resume_point;
DROP INDEX idx_collection_items_page;
