SET LOCAL lock_timeout = '500ms';

CREATE DOMAIN mac32 AS bytea CHECK (octet_length(VALUE) = 32);

CREATE TABLE guest_control (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    mode char(1) NOT NULL CHECK (mode IN ('A', 'B', 'C')),
    epoch bigint NOT NULL CHECK (epoch > 0),
    reader_floor integer NOT NULL CHECK (reader_floor > 0),
    policy_digest mac32 NOT NULL
);

-- A supports ordinary V5 readers only. Bind the initial policy to LF-V2-P11.1-FROZEN-001.
INSERT INTO guest_control (mode, epoch, reader_floor, policy_digest)
VALUES ('A', 1, 5, decode('45650A29D7F4686655B0BC704BD2E6B8F996085FABE6B4C63142938F9CBAF0EB', 'hex'));

CREATE FUNCTION guard_guest_control() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.epoch > OLD.epoch AND
           (NEW.mode = OLD.mode OR (OLD.mode IN ('A', 'C') AND NEW.mode = 'B')
                                OR (OLD.mode = 'B' AND NEW.mode = 'C')) THEN
            RETURN NEW;
        END IF;
    END IF;
    RAISE EXCEPTION 'Invalid guest control transition'
        USING ERRCODE = '23514', CONSTRAINT = 'guest_control_transition';
END
$$;

CREATE TRIGGER guest_control_transition BEFORE UPDATE OR DELETE ON guest_control
FOR EACH ROW EXECUTE FUNCTION guard_guest_control();

CREATE TRIGGER guest_control_no_truncate BEFORE TRUNCATE ON guest_control
FOR EACH STATEMENT EXECUTE FUNCTION guard_guest_control();

REVOKE ALL ON guest_control FROM PUBLIC;

CREATE TABLE guest_identity (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    verifier mac32 UNIQUE,
    issued timestamptz NOT NULL,
    expires timestamptz NOT NULL,
    revoked timestamptz,
    CONSTRAINT identity_duration CHECK (expires = issued + interval '720 hours'),
    CONSTRAINT identity_revocation CHECK (revoked IS NULL OR revoked >= issued)
);

-- No guest backfill. Neither terminal nor reserved payloads are supported before V8.
ALTER TABLE urls
    ADD COLUMN guest_id bigint,
    ADD COLUMN reserved boolean NOT NULL DEFAULT false,
    ADD COLUMN deadline timestamptz,
    ADD COLUMN inactive_at timestamptz,
    ADD COLUMN creator_tag mac32,
    ADD COLUMN creator_kid smallint,
    ADD CONSTRAINT urls_guest_fk FOREIGN KEY (guest_id) REFERENCES guest_identity(id) NOT VALID,
    ADD CONSTRAINT ownership_shape CHECK ((
        NOT reserved AND inactive_at IS NULL AND (
            (guest_id IS NULL AND deadline IS NULL AND creator_tag IS NULL AND creator_kid IS NULL)
            OR
            (guest_id IS NOT NULL AND user_id IS NULL AND expires_at IS NULL AND deleted_at IS NULL
             AND deadline IS NOT NULL AND deadline >= created_at + interval '360 hours'
             AND ((creator_tag IS NULL) = (creator_kid IS NULL)))
        )
    ) IS TRUE) NOT VALID;
