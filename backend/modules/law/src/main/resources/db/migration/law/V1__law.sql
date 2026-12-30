CALL platform.open_module_schema('law');

CREATE TABLE law.matter (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    number text NOT NULL, name text NOT NULL, client_id uuid NOT NULL, other_id uuid, court text, reference text, field text NOT NULL,
    lawyer_id uuid NOT NULL, team uuid[] NOT NULL DEFAULT '{}', confidential boolean NOT NULL DEFAULT false,
    state text NOT NULL DEFAULT 'ASKED' CHECK (state IN ('ASKED', 'OPEN', 'WAITING', 'CLOSED', 'DECLINED')),
    scope_checked boolean NOT NULL DEFAULT false, identity_checked boolean NOT NULL DEFAULT false, terms_checked boolean NOT NULL DEFAULT false,
    arrangement text NOT NULL DEFAULT 'HOURLY' CHECK (arrangement IN ('HOURLY', 'FIXED', 'CAPPED', 'TEXT')), fee numeric CHECK (fee >= 0), terms text, note text,
    conflict_reason text, reviewed_by uuid, review_key text, opened_on date, kept_until date, retention_warned boolean NOT NULL DEFAULT false,
    client_key uuid UNIQUE, trust_balance numeric NOT NULL DEFAULT 0 CHECK (trust_balance >= 0),
    UNIQUE (company_id, id), UNIQUE (company_id, number), FOREIGN KEY (company_id, client_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, other_id) REFERENCES contacts.contact (company_id, id)
);
CREATE INDEX ON law.matter (company_id, client_id);
CREATE INDEX ON law.matter (company_id, other_id);
CREATE INDEX ON law.matter (company_id, lawyer_id);
CREATE INDEX ON law.matter (company_id, kept_until) WHERE state = 'CLOSED';

CREATE TABLE law.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company,
    step int NOT NULL CHECK (step BETWEEN 1 AND 60), hourly numeric NOT NULL CHECK (hourly >= 0),
    work_days int[] NOT NULL, holidays date[] NOT NULL
);
CREATE TABLE law.rate (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    person_id uuid, matter_id uuid, field text, hourly numeric NOT NULL CHECK (hourly >= 0),
    UNIQUE NULLS NOT DISTINCT (company_id, person_id, matter_id, field),
    FOREIGN KEY (company_id, matter_id) REFERENCES law.matter (company_id, id),
    CHECK (num_nonnulls(person_id, matter_id, field) = 1)
);
CREATE INDEX ON law.rate (company_id, matter_id);
CREATE TABLE law.goal (
    company_id uuid NOT NULL REFERENCES platform.company, person_id uuid NOT NULL,
    weekly_minutes int NOT NULL CHECK (weekly_minutes BETWEEN 0 AND 10080), PRIMARY KEY (company_id, person_id)
);
CREATE TABLE law.party (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, matter_id uuid NOT NULL,
    role text NOT NULL CHECK (role IN ('CLIENT', 'OTHER_SIDE', 'WITNESS', 'COUNSEL', 'OTHER')),
    contact_id uuid, name text NOT NULL, former_names text[] NOT NULL DEFAULT '{}', email text, phone text,
    FOREIGN KEY (company_id, matter_id) REFERENCES law.matter (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE INDEX ON law.party (company_id, matter_id);
CREATE INDEX ON law.party (company_id, contact_id);

CREATE TABLE law.deadline_rule (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, days int NOT NULL CHECK (days BETWEEN 0 AND 730), working boolean NOT NULL DEFAULT false,
    warning_days int NOT NULL DEFAULT 3 CHECK (warning_days BETWEEN 0 AND 90), critical boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id)
);
CREATE TABLE law.diary (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, matter_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('DEADLINE', 'HEARING')), number text, name text NOT NULL, due_on date NOT NULL, at_time time,
    court text, place text, people text, rule_id uuid, starts_on date, warning_on date NOT NULL, warned boolean NOT NULL DEFAULT false,
    critical boolean NOT NULL, shared boolean NOT NULL DEFAULT false, state text NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'DONE', 'WITHDRAWN')),
    added_by uuid NOT NULL, confirmed_by uuid, confirmed_at timestamptz, ended_by uuid, ended_at timestamptz, reason text,
    FOREIGN KEY (company_id, matter_id) REFERENCES law.matter (company_id, id),
    FOREIGN KEY (company_id, rule_id) REFERENCES law.deadline_rule (company_id, id), UNIQUE (company_id, number),
    CHECK (confirmed_by IS DISTINCT FROM added_by), CHECK (kind <> 'HEARING' OR (number IS NOT NULL AND at_time IS NOT NULL))
);
CREATE INDEX ON law.diary (company_id, matter_id);
CREATE INDEX ON law.diary (company_id, rule_id);
CREATE INDEX ON law.diary (company_id, due_on) WHERE state = 'OPEN';

CREATE TABLE law.template (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    name text NOT NULL, body text NOT NULL, UNIQUE (company_id, id)
);
CREATE TABLE law.document (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), company_id uuid NOT NULL REFERENCES platform.company, matter_id uuid NOT NULL,
    number text, name text NOT NULL, content_type text NOT NULL, content bytea NOT NULL,
    kind text NOT NULL CHECK (kind IN ('LETTER', 'ENGAGEMENT', 'UPLOAD', 'CLIENT_UPLOAD', 'RECEIPT')),
    shared boolean NOT NULL DEFAULT false, added_at timestamptz NOT NULL DEFAULT now(), added_by uuid, sent_at timestamptz, revoked_at timestamptz,
    access_key uuid UNIQUE, accepted_at timestamptz, accepted_by text, signature text,
    UNIQUE (company_id, number), UNIQUE (company_id, matter_id, id),
    FOREIGN KEY (company_id, matter_id) REFERENCES law.matter (company_id, id)
);
CREATE INDEX ON law.document (company_id, matter_id);

CREATE TABLE law.timer (
    company_id uuid NOT NULL REFERENCES platform.company, person_id uuid NOT NULL, matter_id uuid NOT NULL,
    started_at timestamptz NOT NULL, PRIMARY KEY (company_id, person_id),
    FOREIGN KEY (company_id, matter_id) REFERENCES law.matter (company_id, id)
);
CREATE INDEX ON law.timer (company_id, matter_id);
CREATE TABLE law.bill (
    id uuid PRIMARY KEY, company_id uuid NOT NULL REFERENCES platform.company, matter_id uuid NOT NULL,
    date date NOT NULL, state text NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'ISSUED', 'CANCELLED')),
    fees numeric NOT NULL CHECK (fees >= 0), expenses numeric NOT NULL CHECK (expenses >= 0), adjustment numeric NOT NULL DEFAULT 0, reason text,
    invoice_id uuid, UNIQUE (company_id, invoice_id), UNIQUE (company_id, matter_id, id),
    FOREIGN KEY (company_id, matter_id) REFERENCES law.matter (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CREATE INDEX ON law.bill (company_id, matter_id);
CREATE UNIQUE INDEX one_draft_per_matter ON law.bill (company_id, matter_id) WHERE state = 'DRAFT';
CREATE TABLE law.work (
    id uuid PRIMARY KEY, company_id uuid NOT NULL REFERENCES platform.company, matter_id uuid NOT NULL,
    person_id uuid NOT NULL, date date NOT NULL, name text NOT NULL,
    minutes int NOT NULL CHECK (minutes >= 0), charged_minutes int NOT NULL CHECK (charged_minutes >= minutes),
    hourly numeric NOT NULL CHECK (hourly >= 0), amount numeric NOT NULL CHECK (amount >= 0),
    kind text NOT NULL CHECK (kind IN ('TIME', 'EXPENSE')), receipt_id uuid, bill_id uuid,
    FOREIGN KEY (company_id, matter_id) REFERENCES law.matter (company_id, id),
    FOREIGN KEY (company_id, matter_id, bill_id) REFERENCES law.bill (company_id, matter_id, id),
    FOREIGN KEY (company_id, matter_id, receipt_id) REFERENCES law.document (company_id, matter_id, id)
);
CREATE INDEX ON law.work (company_id, matter_id, date);
CREATE INDEX ON law.work (company_id, matter_id, bill_id);
CREATE INDEX ON law.work (company_id, matter_id, receipt_id);

CREATE TABLE law.trust (
    id uuid PRIMARY KEY, company_id uuid NOT NULL REFERENCES platform.company, matter_id uuid NOT NULL,
    number text NOT NULL, kind text NOT NULL CHECK (kind IN ('RECEIPT', 'PAYMENT', 'BILL', 'CORRECTION')),
    amount numeric NOT NULL CHECK (amount <> 0), reason text NOT NULL, asked_by uuid NOT NULL, asked_on date NOT NULL,
    approved_by uuid, rejected_at timestamptz, posted_on date, bill_id uuid, reverses_id uuid, entry_id uuid, settlement_id uuid,
    UNIQUE (company_id, number), UNIQUE (company_id, matter_id, id),
    FOREIGN KEY (company_id, matter_id) REFERENCES law.matter (company_id, id),
    FOREIGN KEY (company_id, matter_id, bill_id) REFERENCES law.bill (company_id, matter_id, id),
    FOREIGN KEY (company_id, matter_id, reverses_id) REFERENCES law.trust (company_id, matter_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id),
    CHECK (approved_by IS DISTINCT FROM asked_by)
);
CREATE INDEX ON law.trust (company_id, matter_id, posted_on);
CREATE INDEX ON law.trust (company_id, matter_id, bill_id);
CREATE INDEX ON law.trust (company_id, entry_id);
CREATE UNIQUE INDEX one_active_trust_correction ON law.trust (company_id, reverses_id) WHERE rejected_at IS NULL;
CREATE INDEX ON law.trust (company_id, matter_id, reverses_id);
CREATE TABLE law.reconciliation (
    company_id uuid NOT NULL REFERENCES platform.company, month_end date NOT NULL,
    statement numeric NOT NULL, ledger numeric NOT NULL, liability numeric NOT NULL, matters numeric NOT NULL, note text, checked_by uuid NOT NULL, checked_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, month_end)
);

DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['matter', 'template', 'deadline_rule'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'law.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'law' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'law.' || t);
    END LOOP;
END $$;

-- The public controller sets exactly one key before reading any business rows.
CREATE POLICY matter_access ON law.matter AS RESTRICTIVE USING (
    CASE
        WHEN nullif(current_setting('modulyard.law_client', true), '') IS NOT NULL
            THEN client_key::text = current_setting('modulyard.law_client', true)
        WHEN nullif(current_setting('modulyard.law_letter', true), '') IS NOT NULL
            THEN false
        ELSE NOT confidential OR platform.acting_user() = lawyer_id OR platform.acting_user() = ANY(team) OR
             current_setting('modulyard.law_conflicts', true) = 'on' OR
             (platform.acting_user() IS NULL AND current_setting('modulyard.law_morning', true) = 'on')
    END
) WITH CHECK (
    platform.acting_user() IS NULL OR NOT confidential OR platform.acting_user() = lawyer_id OR platform.acting_user() = ANY(team)
);
DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['party', 'diary', 'document', 'timer', 'bill', 'work', 'trust', 'rate'] LOOP
        EXECUTE format('CREATE POLICY matter_access ON law.%1$I AS RESTRICTIVE USING
            (EXISTS (SELECT 1 FROM law.matter m WHERE m.company_id = %1$I.company_id AND m.id = %1$I.matter_id)%2$s)', t,
            CASE t WHEN 'rate' THEN ' OR matter_id IS NULL'
                   WHEN 'document' THEN ' OR access_key::text = nullif(current_setting(''modulyard.law_letter'', true), '''')'
                   ELSE '' END);
    END LOOP;
END $$;
