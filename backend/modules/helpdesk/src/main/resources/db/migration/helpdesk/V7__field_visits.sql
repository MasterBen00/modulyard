-- Going to a customer: when, who, what to check, what was used, and the signature at the end.
CREATE TABLE helpdesk.visit_kind (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    minutes      integer NOT NULL DEFAULT 60 CHECK (minutes BETWEEN 5 AND 1440),
    needs_sign   boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('helpdesk.visit_kind');
CALL platform.protect_company_table('helpdesk.visit_kind');
CREATE TABLE helpdesk.visit_kind_step (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL CHECK (btrim(text) <> ''),
    needed     boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES helpdesk.visit_kind (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('helpdesk.visit_kind_step');
CREATE TABLE helpdesk.visit (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    number       text    NOT NULL,
    title        text    NOT NULL CHECK (btrim(title) <> ''),
    kind_id      uuid,
    ticket_id    uuid,
    contact_id   uuid,
    address      text    NOT NULL,
    phone        text,
    member_id    uuid REFERENCES platform.app_user,
    starts_at    timestamptz,
    minutes      integer NOT NULL DEFAULT 60 CHECK (minutes BETWEEN 5 AND 1440),
    state        text    NOT NULL DEFAULT 'PLANNED' CHECK (state IN ('PLANNED', 'ON_WAY', 'WORKING', 'DONE', 'CANCELLED')),
    instructions text,
    report       text,
    signer       text,
    no_signature text,
    signature    bytea,
    left_at      timestamptz,
    arrived_at   timestamptz,
    finished_at  timestamptz,
    needs_sign   boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK ((state = 'DONE') = (finished_at IS NOT NULL)),
    FOREIGN KEY (company_id, kind_id) REFERENCES helpdesk.visit_kind (company_id, id),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('helpdesk.visit');
CALL platform.protect_company_table('helpdesk.visit');
CREATE INDEX ON helpdesk.visit (company_id, starts_at);
CREATE INDEX ON helpdesk.visit (company_id, ticket_id) WHERE ticket_id IS NOT NULL;
CREATE TABLE helpdesk.visit_step (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL CHECK (btrim(text) <> ''),
    needed     boolean NOT NULL DEFAULT false,
    done       boolean NOT NULL DEFAULT false,
    note       text,
    FOREIGN KEY (company_id, parent_id) REFERENCES helpdesk.visit (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('helpdesk.visit_step');
CREATE TABLE helpdesk.visit_part (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    text       text    NOT NULL CHECK (btrim(text) <> ''),
    quantity   numeric NOT NULL CHECK (quantity > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES helpdesk.visit (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('helpdesk.visit_part');
