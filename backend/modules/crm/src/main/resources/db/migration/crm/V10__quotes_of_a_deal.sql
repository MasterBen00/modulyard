-- Which quotes were made from a deal. The quote itself belongs to Sales, which an app may not have, so there is no key to it here.
CREATE TABLE crm.deal_quote (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    deal_id    uuid NOT NULL,
    quote_id   uuid NOT NULL,
    UNIQUE (company_id, quote_id),
    FOREIGN KEY (company_id, deal_id) REFERENCES crm.deal (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('crm.deal_quote');
CREATE INDEX ON crm.deal_quote (company_id, deal_id);
