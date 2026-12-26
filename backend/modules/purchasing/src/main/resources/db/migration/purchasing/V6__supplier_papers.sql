-- Papers a supplier has to show, such as a licence or insurance, and until when they count.
CREATE TABLE purchasing.supplier_paper (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    contact_id  uuid    NOT NULL,
    name        text    NOT NULL CHECK (btrim(name) <> ''),
    kind        text    NOT NULL CHECK (kind IN ('REGISTRATION', 'TAX', 'LICENCE', 'INSURANCE', 'QUALITY', 'BANK', 'CONDUCT', 'OTHER')),
    paper_number text,
    issued_on   date,
    expires_on  date,
    needed      boolean NOT NULL DEFAULT false,
    state       text    NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING', 'ACCEPTED', 'REFUSED')),
    decided_by  uuid REFERENCES platform.app_user,
    decided_on  date,
    note        text,
    -- The end date the supplier was already written to about.
    asked_for   date,
    UNIQUE (company_id, id),
    CHECK (expires_on >= issued_on),
    CHECK ((state = 'WAITING') = (decided_on IS NULL)),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.make_record_table('purchasing.supplier_paper');
CALL platform.protect_company_table('purchasing.supplier_paper');
CREATE INDEX ON purchasing.supplier_paper (company_id, contact_id);
