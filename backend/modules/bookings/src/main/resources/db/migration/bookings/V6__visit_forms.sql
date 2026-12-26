-- Questions and an agreement for the customer before a visit. The answers keep the words that were asked then.
ALTER TABLE bookings.service ADD COLUMN agreement text;
CREATE TABLE bookings.service_question (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    question   text    NOT NULL CHECK (btrim(question) <> ''),
    kind       text    NOT NULL DEFAULT 'TEXT' CHECK (kind IN ('TEXT', 'YES_NO', 'CHOICE')),
    choices    text,
    needed     boolean NOT NULL DEFAULT false,
    CHECK ((kind = 'CHOICE') = (choices IS NOT NULL)),
    FOREIGN KEY (company_id, parent_id) REFERENCES bookings.service (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON bookings.service_question (company_id, parent_id);
CREATE TABLE bookings.visit_form (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    booking_id uuid        NOT NULL,
    name       text        NOT NULL,
    answers    jsonb       NOT NULL,
    agreement  text,
    sent_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, booking_id),
    FOREIGN KEY (company_id, booking_id) REFERENCES bookings.booking (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('bookings.service_question');
CALL platform.protect_company_table('bookings.visit_form');
