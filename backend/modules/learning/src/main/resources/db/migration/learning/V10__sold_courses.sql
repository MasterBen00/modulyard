-- Courses that belong to an item. Whoever has paid for the item gets them.
CREATE TABLE learning.offer (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    item_id    uuid NOT NULL,
    days       integer CHECK (days BETWEEN 1 AND 3660),
    active     boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id),
    UNIQUE (company_id, item_id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.make_record_table('learning.offer');
CALL platform.protect_company_table('learning.offer');
CREATE TABLE learning.offer_course (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    course_id  uuid    NOT NULL,
    UNIQUE (company_id, parent_id, course_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES learning.offer (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
CALL platform.protect_company_table('learning.offer_course');
-- One paid document and one offer. The document lives in another module, so there is no foreign key to it.
CREATE TABLE learning.purchase (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL,
    offer_id    uuid    NOT NULL,
    contact_id  uuid    NOT NULL,
    source_type text    NOT NULL,
    source_id   text    NOT NULL,
    places      integer NOT NULL CHECK (places >= 0),
    given       integer NOT NULL DEFAULT 0,
    paid_on     date    NOT NULL,
    state       text    NOT NULL CHECK (state IN ('PAID', 'ENDED')),
    UNIQUE (company_id, id),
    UNIQUE (company_id, source_type, source_id, offer_id),
    FOREIGN KEY (company_id, offer_id) REFERENCES learning.offer (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('learning.purchase');
CALL platform.protect_company_table('learning.purchase');
CREATE TABLE learning.seat (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    purchase_id uuid        NOT NULL,
    contact_id  uuid        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, purchase_id, contact_id),
    FOREIGN KEY (company_id, purchase_id) REFERENCES learning.purchase (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE INDEX ON learning.seat (company_id, contact_id);
CALL platform.protect_company_table('learning.seat');
-- The buyer's own page to hand out places.
CREATE TABLE learning.seat_link (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    purchase_id uuid        NOT NULL,
    token_hash  bytea       NOT NULL UNIQUE,
    ends_at     timestamptz NOT NULL,
    FOREIGN KEY (company_id, purchase_id) REFERENCES learning.purchase (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('learning.seat_link');
ALTER TABLE learning.enrolment ADD COLUMN open_until date;
ALTER TABLE learning.enrolment DROP CONSTRAINT enrolment_how_check;
ALTER TABLE learning.enrolment ADD CONSTRAINT enrolment_how_check CHECK (how IN ('PERSON', 'ROLE', 'DEPARTMENT', 'POSITION', 'SELF', 'PUBLIC', 'RULE', 'BOUGHT'));
