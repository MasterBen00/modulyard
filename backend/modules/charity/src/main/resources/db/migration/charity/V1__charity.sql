CALL platform.open_module_schema('charity');

CREATE TABLE charity.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company, page_open boolean NOT NULL DEFAULT false, note text, how_to_pay text, amounts int[] NOT NULL DEFAULT '{10,25,50,100}', account_id uuid, thanks text, call_from numeric CHECK (call_from > 0), remind boolean NOT NULL DEFAULT true,
    tax_percent numeric CHECK (tax_percent > 0 AND tax_percent <= 100), tax_text text, two_people boolean NOT NULL DEFAULT true, help_open boolean NOT NULL DEFAULT false, volunteers_open boolean NOT NULL DEFAULT false, somebody_id uuid
);
-- Money with a purpose. What came in and went out is read from the books, through its cost centre.
CREATE TABLE charity.fund (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), restricted boolean NOT NULL DEFAULT false, purpose text, opening numeric NOT NULL DEFAULT 0, cost_centre_id uuid, usual boolean NOT NULL DEFAULT false, note text, UNIQUE (company_id, id)
);
CREATE TABLE charity.appeal (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'OPEN', 'CLOSED')), fund_id uuid, goal numeric CHECK (goal > 0), starts_on date, ends_on date, short text, about text, picture uuid, listed boolean NOT NULL DEFAULT true, names boolean NOT NULL DEFAULT true, people_pages boolean NOT NULL DEFAULT false,
    matched_by text, match_percent numeric CHECK (match_percent > 0 AND match_percent <= 1000), match_most numeric CHECK (match_most > 0), thanks text, cost numeric CHECK (cost >= 0), note text, UNIQUE (company_id, id), CHECK (ends_on >= starts_on), FOREIGN KEY (company_id, fund_id) REFERENCES charity.fund (company_id, id)
);
CREATE TABLE charity.appeal_amount (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, amount numeric NOT NULL CHECK (amount > 0), text text, FOREIGN KEY (company_id, parent_id) REFERENCES charity.appeal (company_id, id) ON DELETE CASCADE
);
CREATE TABLE charity.appeal_news (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, date date NOT NULL, title text NOT NULL CHECK (btrim(title) <> ''), text text, FOREIGN KEY (company_id, parent_id) REFERENCES charity.appeal (company_id, id) ON DELETE CASCADE
);
-- Somebody collects for an appeal with a page of their own, such as for a run.
CREATE TABLE charity.fundraiser (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), appeal_id uuid NOT NULL, contact_id uuid NOT NULL, person text NOT NULL, state text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'OPEN', 'CLOSED')), goal numeric CHECK (goal > 0), story text, key uuid NOT NULL DEFAULT gen_random_uuid(),
    UNIQUE (company_id, id), FOREIGN KEY (company_id, appeal_id) REFERENCES charity.appeal (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE charity.giver (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL, contact_id uuid NOT NULL, address text, thank_by text NOT NULL DEFAULT 'EMAIL' CHECK (thank_by IN ('EMAIL', 'LETTER', 'PHONE', 'NOTHING')), anonymous boolean NOT NULL DEFAULT false, statement boolean NOT NULL DEFAULT true, tax_from date, tax_until date, source text,
    total numeric NOT NULL DEFAULT 0, gifts int NOT NULL DEFAULT 0, first_on date, last_on date, largest numeric, key uuid NOT NULL DEFAULT gen_random_uuid(), note text, UNIQUE (company_id, id), CHECK (tax_until >= tax_from), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
-- A gift that comes again and again.
CREATE TABLE charity.promise (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL, contact_id uuid NOT NULL, amount numeric NOT NULL CHECK (amount > 0), every text NOT NULL CHECK (every IN ('MONTH', 'QUARTER', 'YEAR')), pay_by text NOT NULL CHECK (pay_by IN ('CARD', 'BANK')), state text NOT NULL CHECK (state IN ('NEW', 'ACTIVE', 'PAUSED', 'ENDED')),
    starts_on date NOT NULL, next_on date, day int NOT NULL CHECK (day BETWEEN 1 AND 31), until_on date, fund_id uuid, appeal_id uuid, tax boolean NOT NULL DEFAULT false, pay_ref text, trouble text, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, fund_id) REFERENCES charity.fund (company_id, id), FOREIGN KEY (company_id, appeal_id) REFERENCES charity.appeal (company_id, id)
);
CREATE TABLE charity.grant_won (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), contact_id uuid NOT NULL, state text NOT NULL DEFAULT 'IDEA' CHECK (state IN ('IDEA', 'ASKED', 'WON', 'LOST', 'DONE')), asked numeric CHECK (asked > 0), amount numeric CHECK (amount > 0), ask_until date, answer_on date, starts_on date, ends_on date, fund_id uuid, link text, about text, note text,
    UNIQUE (company_id, id), CHECK (ends_on >= starts_on), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, fund_id) REFERENCES charity.fund (company_id, id)
);
CREATE TABLE charity.grant_task (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, parent_id uuid NOT NULL, position int NOT NULL, text text NOT NULL CHECK (btrim(text) <> ''), due_on date NOT NULL, done_on date, FOREIGN KEY (company_id, parent_id) REFERENCES charity.grant_won (company_id, id) ON DELETE CASCADE
);
CREATE TABLE charity.box (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), place text, contact_id uuid, state text NOT NULL DEFAULT 'HOME' CHECK (state IN ('HOME', 'OUT', 'GONE')), out_on date, days int NOT NULL DEFAULT 30 CHECK (days BETWEEN 1 AND 365), counted_on date, fund_id uuid, appeal_id uuid, note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, fund_id) REFERENCES charity.fund (company_id, id), FOREIGN KEY (company_id, appeal_id) REFERENCES charity.appeal (company_id, id)
);
CREATE TABLE charity.claim (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, from_on date NOT NULL, to_on date NOT NULL, gifts int NOT NULL, base numeric NOT NULL, percent numeric NOT NULL, amount numeric NOT NULL, state text NOT NULL CHECK (state IN ('MADE', 'PAID', 'CANCELLED')), paid_on date, entry_id uuid, note text, UNIQUE (company_id, id), UNIQUE (company_id, number)
);
CREATE TABLE charity.gift (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, name text NOT NULL, contact_id uuid NOT NULL, state text NOT NULL CHECK (state IN ('EXPECTED', 'RECEIVED', 'RETURNED', 'CANCELLED')), kind text NOT NULL DEFAULT 'MONEY' CHECK (kind IN ('MONEY', 'GOODS')), date date NOT NULL, amount numeric NOT NULL CHECK (amount > 0 OR kind = 'GOODS' AND amount >= 0), what text,
    channel text NOT NULL CHECK (channel IN ('ONLINE', 'DESK', 'BOX', 'REGULAR', 'GRANT')), fund_id uuid NOT NULL, appeal_id uuid, fundraiser_id uuid, promise_id uuid, grant_id uuid, box_id uuid, claim_id uuid, anonymous boolean NOT NULL DEFAULT false, in_memory text, message text, tax boolean NOT NULL DEFAULT false,
    method text, reference text, thanked_on date, receipt_id uuid, entry_id uuid, key uuid NOT NULL DEFAULT gen_random_uuid(), due_on date, later boolean NOT NULL DEFAULT false, tries int NOT NULL DEFAULT 0, try_on date, asked boolean NOT NULL DEFAULT false, reminded_on date, trouble text, note text, request_id uuid,
    UNIQUE (company_id, id), UNIQUE (company_id, number), UNIQUE (company_id, key), UNIQUE (company_id, request_id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, fund_id) REFERENCES charity.fund (company_id, id), FOREIGN KEY (company_id, appeal_id) REFERENCES charity.appeal (company_id, id), FOREIGN KEY (company_id, fundraiser_id) REFERENCES charity.fundraiser (company_id, id),
    FOREIGN KEY (company_id, promise_id) REFERENCES charity.promise (company_id, id), FOREIGN KEY (company_id, grant_id) REFERENCES charity.grant_won (company_id, id), FOREIGN KEY (company_id, box_id) REFERENCES charity.box (company_id, id), FOREIGN KEY (company_id, claim_id) REFERENCES charity.claim (company_id, id)
);
-- Somebody needs something, and what we gave them.
CREATE TABLE charity.help (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, name text NOT NULL CHECK (btrim(name) <> ''), email text, phone text, address text, people int CHECK (people > 0), contact_id uuid, state text NOT NULL DEFAULT 'ASKED' CHECK (state IN ('ASKED', 'AGREED', 'REFUSED', 'DONE')), kind text, needs text NOT NULL, asked numeric CHECK (asked > 0), amount numeric CHECK (amount > 0), fund_id uuid, again_on date,
    decided_by uuid, decided_on date, reason text, made_by uuid, note text, UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id), FOREIGN KEY (company_id, fund_id) REFERENCES charity.fund (company_id, id)
);
CREATE TABLE charity.given (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL, name text NOT NULL, help_id uuid NOT NULL, date date NOT NULL, kind text NOT NULL CHECK (kind IN ('MONEY', 'GOODS', 'TIME')), what text NOT NULL, amount numeric NOT NULL DEFAULT 0 CHECK (amount >= 0), fund_id uuid, state text NOT NULL CHECK (state IN ('GIVEN', 'UNDONE')), entry_id uuid, request_id uuid,
    UNIQUE (company_id, id), UNIQUE (company_id, number), UNIQUE (company_id, request_id), FOREIGN KEY (company_id, help_id) REFERENCES charity.help (company_id, id), FOREIGN KEY (company_id, fund_id) REFERENCES charity.fund (company_id, id)
);
CREATE TABLE charity.volunteer (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), contact_id uuid, email text, phone text, state text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'ACTIVE', 'ENDED')), skills text[], days text, checked_until date, agreed_on date, emergency text, hours numeric NOT NULL DEFAULT 0, last_on date, key uuid NOT NULL DEFAULT gen_random_uuid(), note text,
    UNIQUE (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE charity.shift (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL CHECK (btrim(name) <> ''), state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'CANCELLED')), starts_at timestamptz NOT NULL, ends_at timestamptz NOT NULL, place text, needed int NOT NULL DEFAULT 1 CHECK (needed BETWEEN 1 AND 1000), about text, skill text, only_checked boolean NOT NULL DEFAULT false, listed boolean NOT NULL DEFAULT true, coming int NOT NULL DEFAULT 0, reminded_at timestamptz, note_told text, note text,
    UNIQUE (company_id, id), CHECK (ends_at > starts_at)
);
CREATE TABLE charity.signup (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL, shift_id uuid NOT NULL, volunteer_id uuid NOT NULL, state text NOT NULL CHECK (state IN ('COMING', 'CAME', 'MISSED', 'CANCELLED')), hours numeric CHECK (hours >= 0 AND hours <= 100), UNIQUE (company_id, id), FOREIGN KEY (company_id, shift_id) REFERENCES charity.shift (company_id, id), FOREIGN KEY (company_id, volunteer_id) REFERENCES charity.volunteer (company_id, id)
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['fund', 'appeal', 'fundraiser', 'giver', 'promise', 'grant_won', 'box', 'claim', 'gift', 'help', 'given', 'volunteer', 'shift', 'signup'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'charity.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'charity' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'charity.' || t);
    END LOOP;
    FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'charity' AND column_name = 'parent_id' LOOP
        EXECUTE format('CREATE INDEX ON charity.%I (company_id, parent_id, position)', t);
    END LOOP;
END $$;
-- One gift for each day a promise is due, and one place for each person, whatever happens at the same moment.
CREATE UNIQUE INDEX promise_once ON charity.gift (company_id, promise_id, due_on) WHERE promise_id IS NOT NULL;
CREATE UNIQUE INDEX signup_once ON charity.signup (company_id, shift_id, volunteer_id) WHERE state <> 'CANCELLED';
CREATE UNIQUE INDEX usual_once ON charity.fund (company_id) WHERE usual;
CREATE INDEX ON charity.gift (company_id, date);
CREATE INDEX ON charity.giver (company_id, contact_id);
CREATE INDEX ON charity.gift (company_id, contact_id);
CREATE INDEX ON charity.gift (company_id, fund_id);
CREATE INDEX ON charity.gift (company_id, appeal_id);
CREATE INDEX ON charity.gift (company_id, fundraiser_id);
CREATE INDEX ON charity.gift (company_id, grant_id);
CREATE INDEX ON charity.gift (company_id, box_id);
CREATE INDEX ON charity.gift (company_id, claim_id);
CREATE INDEX ON charity.gift (company_id, receipt_id);
CREATE INDEX ON charity.fundraiser (company_id, appeal_id);
CREATE INDEX ON charity.promise (company_id, contact_id);
CREATE INDEX ON charity.promise (company_id, next_on) WHERE state = 'ACTIVE';
CREATE INDEX ON charity.given (company_id, help_id);
CREATE INDEX ON charity.given (company_id, fund_id);
CREATE INDEX ON charity.shift (company_id, starts_at);
CREATE INDEX ON charity.signup (company_id, volunteer_id);
CREATE INDEX ON charity.volunteer (company_id, lower(email));
