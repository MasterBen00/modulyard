-- Customers bring friends. The programme says what both get.
CREATE TABLE marketing.referral_programme (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    for_friend   text    NOT NULL,
    for_customer text    NOT NULL,
    least        numeric CHECK (least >= 0),
    within_days  integer NOT NULL DEFAULT 90 CHECK (within_days BETWEEN 1 AND 730),
    most         integer NOT NULL DEFAULT 10 CHECK (most BETWEEN 1 AND 10000),
    open         boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('marketing.referral_programme');
CALL platform.protect_company_table('marketing.referral_programme');
CREATE TABLE marketing.referral_code (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    programme_id uuid    NOT NULL,
    contact_id   uuid    NOT NULL,
    code         text    NOT NULL,
    open         boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    UNIQUE (company_id, programme_id, contact_id),
    FOREIGN KEY (company_id, programme_id) REFERENCES marketing.referral_programme (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('marketing.referral_code');
CALL platform.protect_company_table('marketing.referral_code');
CREATE TABLE marketing.referral (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    email      text NOT NULL,
    code_id    uuid NOT NULL,
    contact_id uuid,
    state      text NOT NULL DEFAULT 'JOINED' CHECK (state IN ('JOINED', 'BOUGHT', 'REWARDED', 'REFUSED')),
    reason     text,
    joined_on  date NOT NULL,
    bought_on  date,
    -- Tells if several friends came from one place, without keeping the place.
    seen_from  text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, code_id) REFERENCES marketing.referral_code (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('marketing.referral');
CALL platform.protect_company_table('marketing.referral');
-- Somebody is a friend once, whoever asks them.
CREATE UNIQUE INDEX referral_once ON marketing.referral (company_id, email);
CREATE INDEX ON marketing.referral (company_id, code_id);
