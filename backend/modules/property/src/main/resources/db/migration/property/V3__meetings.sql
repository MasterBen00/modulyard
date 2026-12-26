-- Meetings of the owners. Every unit has one vote, split by the shares of its owners.
CREATE TABLE property.meeting (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    property_id uuid        NOT NULL,
    building_id uuid,
    name        text        NOT NULL CHECK (btrim(name) <> ''),
    meets_at    timestamptz NOT NULL,
    place       text,
    agenda      text,
    quorum      integer     NOT NULL CHECK (quorum BETWEEN 0 AND 100),
    state       text        NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'CALLED', 'CLOSED', 'CANCELLED')),
    reached     integer     NOT NULL DEFAULT 0,
    minutes     text,
    -- Units that could vote, kept when the meeting closes, so a later sale changes no result.
    units       integer,
    UNIQUE (company_id, id),
    CHECK ((state = 'CLOSED') = (units IS NOT NULL)),
    FOREIGN KEY (company_id, property_id) REFERENCES property.property (company_id, id),
    FOREIGN KEY (company_id, building_id) REFERENCES property.building (company_id, id)
);
CREATE TABLE property.meeting_topic (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL,
    needs      text    NOT NULL CHECK (needs IN ('HALF', 'TWO_THIRDS', 'ALL')),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, parent_id) REFERENCES property.meeting (company_id, id) ON DELETE CASCADE
);
CREATE TABLE property.meeting_vote (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    topic_id   uuid        NOT NULL,
    unit_id    uuid        NOT NULL,
    contact_id uuid        NOT NULL,
    choice     text        NOT NULL CHECK (choice IN ('YES', 'NO', 'NEITHER')),
    -- The part of the unit that this owner had when voting.
    share      numeric     NOT NULL CHECK (share > 0 AND share <= 100),
    -- Who voted for the owner, when they did not come.
    by_name    text,
    entered_by uuid        NOT NULL REFERENCES platform.app_user,
    entered_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    UNIQUE (company_id, topic_id, unit_id, contact_id),
    FOREIGN KEY (company_id, topic_id) REFERENCES property.meeting_topic (company_id, id),
    FOREIGN KEY (company_id, unit_id) REFERENCES property.unit (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE INDEX ON property.meeting_topic (company_id, parent_id);
CALL platform.make_record_table('property.meeting');
CALL platform.protect_company_table('property.meeting');
CALL platform.protect_company_table('property.meeting_topic');
CALL platform.protect_company_table('property.meeting_vote');
