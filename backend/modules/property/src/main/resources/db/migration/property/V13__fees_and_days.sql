-- What each fee of a lease was from which day on, as for the rent. Rows are only added; an amount of zero ends the fee.
CREATE TABLE property.fee_rate (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    lease_id uuid NOT NULL,
    from_date date NOT NULL,
    text text NOT NULL CHECK (btrim(text) <> ''),
    amount numeric NOT NULL CHECK (amount >= 0),
    tax_group_id uuid,
    reason text,
    made_at timestamptz NOT NULL DEFAULT now(),
    made_by uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    UNIQUE (company_id, lease_id, text, from_date),
    FOREIGN KEY (company_id, lease_id) REFERENCES property.lease (company_id, id),
    FOREIGN KEY (company_id, tax_group_id) REFERENCES catalogue.tax_group (company_id, id)
);
INSERT INTO property.fee_rate (company_id, lease_id, from_date, text, amount, tax_group_id)
SELECT l.company_id, l.id, coalesce(l.bill_from, l.starts_on), f.text, sum(f.amount), min(f.tax_group_id::text)::uuid
  FROM property.lease l JOIN property.lease_fee f ON f.company_id = l.company_id AND f.parent_id = l.id
 WHERE l.state NOT IN ('DRAFT', 'CANCELLED') GROUP BY l.id, f.text ORDER BY l.id, min(f.position);
CALL platform.protect_company_table('property.fee_rate');
REVOKE UPDATE, DELETE ON property.fee_rate FROM modulyard_app;
-- How many of the days of a shared cost somebody pays for, when it is not all of them.
ALTER TABLE property.cost_share ADD COLUMN days integer CHECK (days > 0);
