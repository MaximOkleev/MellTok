ALTER TABLE users ADD COLUMN avatar_jpeg BYTEA;
ALTER TABLE users ADD CONSTRAINT users_avatar_max_size CHECK (avatar_jpeg IS NULL OR octet_length(avatar_jpeg) <= 131072);
