SET LOCAL lock_timeout = '500ms';

ALTER TABLE urls VALIDATE CONSTRAINT urls_guest_fk;
ALTER TABLE urls VALIDATE CONSTRAINT ownership_shape;

CREATE INDEX due_guest ON urls(deadline, id) WHERE guest_id IS NOT NULL AND inactive_at IS NULL;
CREATE INDEX purge_guest ON urls(inactive_at, id) WHERE inactive_at IS NOT NULL;
CREATE INDEX by_guest ON urls(guest_id, id) WHERE guest_id IS NOT NULL;
CREATE INDEX creator_cleanup ON urls(created_at, id) WHERE creator_tag IS NOT NULL;
CREATE INDEX expired_identity ON guest_identity(expires, id);

CREATE TABLE guest_success (
    guest_id bigint NOT NULL REFERENCES guest_identity(id),
    request_id uuid NOT NULL,
    fingerprint mac32 NOT NULL,
    ip_kid smallint NOT NULL,
    ip_tag mac32 NOT NULL,
    at_time timestamptz NOT NULL,
    code varchar(16) COLLATE "C" NOT NULL UNIQUE REFERENCES urls(short_code),
    short_url text NOT NULL,
    PRIMARY KEY (guest_id, request_id)
);
REVOKE ALL ON guest_success FROM PUBLIC;

CREATE INDEX guest_count ON guest_success(guest_id, at_time);
CREATE INDEX network_count ON guest_success(ip_kid, ip_tag, at_time);
CREATE INDEX success_cleanup ON guest_success(at_time);

-- Record actual inserts, never xmin (updates change it too). The marker is
-- private to the trigger owner, scoped to this schema and cleared at commit.
-- Do not give runtime roles membership in the owner or DDL privileges.
CREATE FUNCTION guard_guest_birth() RETURNS trigger LANGUAGE plpgsql
SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    marker oid := to_regclass('pg_temp.linkforge_birth');
BEGIN
    -- Never run privileged SQL against a caller-supplied relation.
    IF marker IS NOT NULL AND NOT EXISTS (
        SELECT FROM pg_class WHERE oid = marker AND relnamespace = pg_my_temp_schema()
            AND relowner = current_user::regrole AND relkind = 'r'
            AND relpersistence = 't' AND relnatts = 5
    ) THEN
        RAISE EXCEPTION 'Unexpected guest birth marker'
            USING ERRCODE = '23514', CONSTRAINT = 'guest_birth_marker';
    END IF;

    IF TG_OP = 'INSERT' AND TG_TABLE_NAME = 'urls' THEN
        IF marker IS NULL THEN
            CREATE TEMP TABLE linkforge_birth (
                source_schema name, code varchar(16) COLLATE "C", url_id bigint,
                guest_id bigint, created_at timestamptz, PRIMARY KEY (source_schema, code)
            ) ON COMMIT DELETE ROWS;
            REVOKE ALL ON pg_temp.linkforge_birth FROM PUBLIC;
        END IF;
        INSERT INTO pg_temp.linkforge_birth
            VALUES (TG_TABLE_SCHEMA, NEW.short_code, NEW.id, NEW.guest_id, NEW.created_at);
    ELSIF TG_OP = 'INSERT' THEN
        IF marker IS NOT NULL THEN
            IF EXISTS (SELECT FROM pg_temp.linkforge_birth
                       WHERE source_schema = TG_TABLE_SCHEMA AND code = NEW.code
                         AND guest_id = NEW.guest_id AND created_at = NEW.at_time) THEN
                RETURN NULL;
            END IF;
        END IF;
        RAISE EXCEPTION 'Success requires a matching URL insert'
            USING ERRCODE = '23514', CONSTRAINT = 'guest_birth_pair';
    END IF;
    RETURN NULL;
END
$$;
REVOKE EXECUTE ON FUNCTION guard_guest_birth() FROM PUBLIC;

CREATE TRIGGER guest_birth AFTER INSERT ON urls
FOR EACH ROW WHEN (NEW.guest_id IS NOT NULL) EXECUTE FUNCTION guard_guest_birth();

-- SET CONSTRAINTS can drain both checks early. DISCARD TEMP can remove
-- even an owner-private marker. Protect writes independently of both.
CREATE FUNCTION guard_guest_mutation() RETURNS trigger LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    top_id xid8 := pg_current_xact_id();
    distance bigint;
BEGIN
    IF TG_OP = 'TRUNCATE' OR (TG_TABLE_NAME = 'guest_success' AND TG_OP = 'UPDATE') THEN
        RAISE EXCEPTION 'Creation history is immutable'
            USING ERRCODE = '23514', CONSTRAINT = 'guest_success_immutable';
    END IF;

    -- xmin identifies a row version, NOT proof of an insert. A visible OLD
    -- version written by this transaction must not be touched again. Include
    -- released savepoints, whose child XIDs can differ from the top XID.
    -- Compute forward distance modulo 2^32; skip older committed versions.
    distance := (OLD.xmin::text::bigint - top_id::xid::text::bigint) & 4294967295;
    IF distance < 2147483648 THEN
        IF distance = 0 OR pg_xact_status((top_id::text::numeric + distance)::text::xid8) = 'in progress' THEN
            RAISE EXCEPTION 'Cannot change or remove an allocation during creation'
                USING ERRCODE = '23514', CONSTRAINT = 'guest_birth_immutable';
        END IF;
    END IF;
    RETURN NULL;
END
$$;

CREATE TRIGGER guest_url_immutable AFTER UPDATE OR DELETE ON urls
FOR EACH ROW WHEN (OLD.guest_id IS NOT NULL) EXECUTE FUNCTION guard_guest_mutation();

CREATE TRIGGER guest_success_immutable AFTER UPDATE OR DELETE ON guest_success
FOR EACH ROW EXECUTE FUNCTION guard_guest_mutation();

CREATE TRIGGER guest_success_no_truncate BEFORE TRUNCATE ON guest_success
FOR EACH STATEMENT EXECUTE FUNCTION guard_guest_mutation();

-- Resolve the ledger in the firing table's schema, never the caller's path.
CREATE FUNCTION verify_guest_pair() RETURNS trigger LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    paired boolean;
BEGIN
    EXECUTE format('SELECT EXISTS (SELECT FROM %I.guest_success
                    WHERE code = $1 AND guest_id = $2 AND at_time = $3)', TG_TABLE_SCHEMA)
        INTO paired USING NEW.short_code, NEW.guest_id, NEW.created_at;
    IF NOT paired THEN
        RAISE EXCEPTION 'Missing matching guest success'
            USING ERRCODE = '23514', CONSTRAINT = 'guest_birth_pair';
    END IF;
    RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER guest_url_pair AFTER INSERT ON urls DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW WHEN (NEW.guest_id IS NOT NULL) EXECUTE FUNCTION verify_guest_pair();

CREATE CONSTRAINT TRIGGER guest_success_pair AFTER INSERT ON guest_success DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION guard_guest_birth();

CREATE TABLE guest_activity (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    url_id bigint NOT NULL REFERENCES urls(id),
    accepted timestamptz NOT NULL
);
CREATE INDEX recent_three ON guest_activity(url_id, accepted DESC, id DESC);

CREATE TABLE guest_repeat (
    url_id bigint NOT NULL REFERENCES urls(id),
    kid smallint NOT NULL,
    visitor mac32 NOT NULL,
    accepted timestamptz NOT NULL,
    PRIMARY KEY (url_id, kid, visitor)
);
CREATE INDEX repeat_cleanup ON guest_repeat(accepted);

CREATE TABLE guest_sweep (
    url_id bigint PRIMARY KEY REFERENCES urls(id),
    first_queued timestamptz NOT NULL,
    queued timestamptz NOT NULL
);
CREATE INDEX click_purge ON click_events(url_id, clicked_at, id);
CREATE INDEX sweep_age ON guest_sweep(queued, url_id);

CREATE TABLE claim_receipt (
    account bigint NOT NULL REFERENCES users(id),
    request_id uuid NOT NULL,
    fingerprint mac32 NOT NULL,
    claimed timestamptz NOT NULL,
    codes varchar(16)[] NOT NULL,
    PRIMARY KEY (account, request_id),
    CONSTRAINT receipt_size CHECK (cardinality(codes) BETWEEN 1 AND 100)
);
CREATE INDEX receipt_cleanup ON claim_receipt(claimed);
