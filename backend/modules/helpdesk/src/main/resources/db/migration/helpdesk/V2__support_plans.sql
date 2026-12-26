-- What customers bought from the help desk: tickets every month, and quicker answers.
CREATE TABLE helpdesk.support_plan (
    id                uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id        uuid NOT NULL REFERENCES platform.company,
    name              text NOT NULL CHECK (btrim(name) <> ''),
    tickets           integer CHECK (tickets BETWEEN 0 AND 100000), -- a month; empty: as many as they like
    service_target_id uuid, -- instead of the one of the queue
    note              text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, service_target_id) REFERENCES helpdesk.service_target (company_id, id)
);
CREATE TABLE helpdesk.support_contract (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL,
    contact_id uuid NOT NULL,
    plan_id    uuid NOT NULL,
    starts_on  date NOT NULL,
    ends_on    date,
    note       text,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, plan_id) REFERENCES helpdesk.support_plan (company_id, id)
);
CREATE INDEX ON helpdesk.support_contract (company_id, contact_id);
CALL platform.make_record_table('helpdesk.support_plan');
CALL platform.make_record_table('helpdesk.support_contract');
CALL platform.protect_company_table('helpdesk.support_plan');
CALL platform.protect_company_table('helpdesk.support_contract');
