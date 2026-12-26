-- Where money for a contact goes. A changed account is not used until somebody else approved it.
CREATE TABLE contacts.bank_account (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid NOT NULL REFERENCES platform.company,
    contact_id     uuid NOT NULL,
    account_name   text NOT NULL CHECK (btrim(account_name) <> ''),
    account_number text NOT NULL CHECK (btrim(account_number) <> ''),
    bank           text NOT NULL CHECK (btrim(bank) <> ''),
    branch         text,
    bank_code      text,
    checked_how    text,
    state          text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'APPROVED', 'REFUSED', 'OLD')),
    changed_by     uuid REFERENCES platform.app_user,
    approved_by    uuid REFERENCES platform.app_user,
    approved_at    timestamptz,
    UNIQUE (company_id, id),
    CHECK (state <> 'APPROVED' OR approved_at IS NOT NULL),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('contacts.bank_account');
CALL platform.protect_company_table('contacts.bank_account');
-- Money goes to one place.
CREATE UNIQUE INDEX ON contacts.bank_account (company_id, contact_id) WHERE state = 'APPROVED' AND archived_at IS NULL;
