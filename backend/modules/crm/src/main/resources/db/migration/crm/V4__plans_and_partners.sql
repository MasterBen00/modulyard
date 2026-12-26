-- What we want with a big customer this year, and who decides there.
CREATE TABLE crm.account_plan (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    contact_id uuid    NOT NULL,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    starts_on  date    NOT NULL,
    ends_on    date    NOT NULL,
    goal       numeric CHECK (goal >= 0),
    wants      text,
    our_steps  text,
    dangers    text,
    UNIQUE (company_id, id),
    CHECK (ends_on >= starts_on),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('crm.account_plan');
CALL platform.protect_company_table('crm.account_plan');
CREATE TABLE crm.plan_person (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    contact_id uuid    NOT NULL,
    role       text    NOT NULL CHECK (role IN ('DECIDES', 'PAYS', 'ADVISES', 'USES', 'OPENS')),
    view       text    NOT NULL DEFAULT 'UNKNOWN' CHECK (view IN ('FOR', 'NEUTRAL', 'AGAINST', 'UNKNOWN')),
    next_step  text,
    FOREIGN KEY (company_id, parent_id) REFERENCES crm.account_plan (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.protect_company_table('crm.plan_person');
CREATE INDEX ON crm.plan_person (company_id, contact_id);
-- Somebody who brings us deals, and what they get for one that is won.
CREATE TABLE crm.partner (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    contact_id uuid    NOT NULL,
    name       text    NOT NULL,
    percent    numeric NOT NULL CHECK (percent >= 0 AND percent <= 100),
    note       text,
    UNIQUE (company_id, id),
    UNIQUE (company_id, contact_id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('crm.partner');
CALL platform.protect_company_table('crm.partner');
ALTER TABLE crm.deal ADD COLUMN partner_id uuid;
-- Copied from the partner, so a later change counts for new deals only.
ALTER TABLE crm.deal ADD COLUMN partner_percent numeric CHECK (partner_percent >= 0 AND partner_percent <= 100);
ALTER TABLE crm.deal ADD FOREIGN KEY (company_id, partner_id) REFERENCES crm.partner (company_id, id);
CREATE INDEX ON crm.deal (company_id, partner_id) WHERE partner_id IS NOT NULL;
