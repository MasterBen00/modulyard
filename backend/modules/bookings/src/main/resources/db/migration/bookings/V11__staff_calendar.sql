CREATE TABLE bookings.calendar_feed (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    user_id    uuid NOT NULL REFERENCES platform.app_user,
    token_hash bytea NOT NULL UNIQUE,
    made_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, user_id)
);

CREATE INDEX ON bookings.resource (company_id, user_id) WHERE archived_at IS NULL;
