-- Dearer or cheaper at some times. One rule counts: one for the service itself goes before a general one, and the newest goes first.
CREATE TABLE bookings.price_rule (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    service_id uuid,
    percent    numeric NOT NULL CHECK (percent BETWEEN -100 AND 500 AND percent <> 0),
    from_time  text CHECK (from_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    to_time    text CHECK (to_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    from_day   date,
    to_day     date CHECK (to_day >= from_day),
    active     boolean NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, service_id) REFERENCES bookings.service (company_id, id)
);
CREATE TABLE bookings.price_rule_day (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    weekday    text    NOT NULL CHECK (weekday IN ('MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY')),
    FOREIGN KEY (company_id, parent_id) REFERENCES bookings.price_rule (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON bookings.price_rule_day (company_id, parent_id);
CALL platform.make_record_table('bookings.price_rule');
CALL platform.protect_company_table('bookings.price_rule');
CALL platform.protect_company_table('bookings.price_rule_day');
