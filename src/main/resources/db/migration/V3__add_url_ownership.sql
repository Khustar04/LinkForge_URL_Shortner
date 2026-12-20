ALTER TABLE urls
    ADD COLUMN user_id BIGINT,
    ADD CONSTRAINT urls_user_id_fkey FOREIGN KEY (user_id) REFERENCES users (id);

CREATE INDEX urls_owner_created_id_idx ON urls (user_id, created_at DESC, id DESC);
