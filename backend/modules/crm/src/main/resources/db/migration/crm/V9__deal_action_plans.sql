CREATE TABLE crm.deal_commitment (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    deal_id uuid NOT NULL,
    title text NOT NULL,
    due_on date NOT NULL,
    side text NOT NULL CHECK (side IN ('AGENCY', 'CUSTOMER')),
    done_at timestamptz,
    acknowledged_by text,
    FOREIGN KEY (company_id, deal_id) REFERENCES crm.deal (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('crm.deal_commitment');
CREATE INDEX ON crm.deal_commitment (company_id, deal_id, due_on);

CREATE TABLE crm.deal_plan_link (
    company_id uuid NOT NULL REFERENCES platform.company,
    deal_id uuid NOT NULL,
    contact_id uuid NOT NULL,
    token_hash bytea NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (company_id, deal_id),
    FOREIGN KEY (company_id, deal_id) REFERENCES crm.deal (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.protect_company_table('crm.deal_plan_link');
