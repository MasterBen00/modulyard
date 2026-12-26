-- A broken thing of a customer: what it is, whether the warranty counts, and what the repair costs.
CREATE TABLE helpdesk.repair (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid    NOT NULL REFERENCES platform.company,
    ticket_id       uuid,
    contact_id      uuid    NOT NULL,
    number          text    NOT NULL,
    product         text    NOT NULL CHECK (btrim(product) <> ''),
    serial          text,
    bought_on       date,
    warranty_months integer NOT NULL DEFAULT 0 CHECK (warranty_months BETWEEN 0 AND 600),
    warranty_until  date,
    warranty        text    NOT NULL DEFAULT 'NO' CHECK (warranty IN ('YES', 'NO')),
    decision        text    NOT NULL DEFAULT 'DATE' CHECK (decision IN ('DATE', 'YES', 'NO')),
    decision_reason text,
    problem         text    NOT NULL,
    condition       text,
    found           text,
    assignee_id     uuid REFERENCES platform.app_user,
    promised_on     date,
    state           text    NOT NULL DEFAULT 'RECEIVED' CHECK (state IN ('RECEIVED', 'QUOTED', 'AGREED', 'READY', 'RETURNED', 'DECLINED')),
    received_on     date    NOT NULL,
    returned_on     date,
    total           numeric NOT NULL DEFAULT 0 CHECK (total >= 0),
    customer_pays   numeric NOT NULL DEFAULT 0 CHECK (customer_pays >= 0),
    note            text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, number),
    CHECK (decision = 'DATE' OR btrim(coalesce(decision_reason, '')) <> ''),
    CHECK ((state = 'RETURNED') = (returned_on IS NOT NULL)),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('helpdesk.repair');
CALL platform.protect_company_table('helpdesk.repair');
CREATE INDEX ON helpdesk.repair (company_id, contact_id);
CREATE INDEX ON helpdesk.repair (company_id, lower(serial)) WHERE serial IS NOT NULL;
CREATE TABLE helpdesk.repair_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    kind       text    NOT NULL CHECK (kind IN ('PART', 'WORK')),
    text       text    NOT NULL CHECK (btrim(text) <> ''),
    quantity   numeric NOT NULL CHECK (quantity > 0),
    price      numeric NOT NULL CHECK (price >= 0),
    never_free boolean,
    FOREIGN KEY (company_id, parent_id) REFERENCES helpdesk.repair (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('helpdesk.repair_line');
