-- Calls go from browser to browser. The server only says who is there and passes on how they reach each other.
CREATE TABLE chat.call (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    channel_id uuid        NOT NULL,
    started_by uuid        NOT NULL REFERENCES platform.app_user,
    started_at timestamptz NOT NULL DEFAULT now(),
    ended_at   timestamptz,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, channel_id) REFERENCES chat.channel (company_id, id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX call_one_open ON chat.call (company_id, channel_id) WHERE ended_at IS NULL;
CALL platform.protect_company_table('chat.call');

-- One window of one person. Somebody who is not heard from for a while is gone.
CREATE TABLE chat.call_place (
    id         uuid PRIMARY KEY,
    company_id uuid        NOT NULL REFERENCES platform.company,
    call_id    uuid        NOT NULL,
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    seen_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, call_id) REFERENCES chat.call (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON chat.call_place (company_id, call_id);
CALL platform.protect_company_table('chat.call_place');

-- Waits only until the other window picks it up.
CREATE TABLE chat.call_note (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid  NOT NULL REFERENCES platform.company,
    from_place uuid  NOT NULL,
    to_place   uuid  NOT NULL,
    body       jsonb NOT NULL,
    FOREIGN KEY (company_id, from_place) REFERENCES chat.call_place (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, to_place) REFERENCES chat.call_place (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON chat.call_note (company_id, to_place);
CALL platform.protect_company_table('chat.call_note');
