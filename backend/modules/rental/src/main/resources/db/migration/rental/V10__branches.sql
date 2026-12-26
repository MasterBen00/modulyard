-- Units stand in a branch. A rental may end in another one, and a move brings units from one to the other.
ALTER TABLE rental.unit ADD COLUMN branch_id uuid, ADD FOREIGN KEY (company_id, branch_id) REFERENCES platform.branch (company_id, id);
ALTER TABLE rental.block ADD COLUMN to_branch_id uuid, ADD FOREIGN KEY (company_id, to_branch_id) REFERENCES platform.branch (company_id, id);
ALTER TABLE rental.contract ADD COLUMN return_branch_id uuid, ADD COLUMN oneway_each numeric CHECK (oneway_each >= 0), ADD FOREIGN KEY (company_id, return_branch_id) REFERENCES platform.branch (company_id, id);

ALTER TABLE rental.charge DROP CONSTRAINT charge_kind_check;
ALTER TABLE rental.charge ADD CONSTRAINT charge_kind_check CHECK (kind IN ('RENT', 'EXTENSION', 'SHORTER', 'EARLY', 'SWAP', 'LATE', 'METER', 'FUEL', 'DAMAGE', 'MISSING', 'REPAIR', 'OTHER', 'COVER', 'OPERATOR', 'BUY', 'ONEWAY'));

CREATE TABLE rental.route (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL,
    from_id    uuid    NOT NULL,
    to_id      uuid    NOT NULL,
    price      numeric NOT NULL CHECK (price >= 0),
    both_ways  boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, id),
    CHECK (from_id <> to_id),
    FOREIGN KEY (company_id, from_id) REFERENCES platform.branch (company_id, id),
    FOREIGN KEY (company_id, to_id) REFERENCES platform.branch (company_id, id)
);
CALL platform.make_record_table('rental.route');
CALL platform.protect_company_table('rental.route');

-- Rentals and moves that decide where a unit is, with where it starts and where it ends up. What is back already says so on the unit itself.
CREATE VIEW rental.unit_move WITH (security_invoker = true) AS
    SELECT t.unit_id, t.during, t.contract_id, t.block_id, c.branch_id AS starts_in, coalesce(c.return_branch_id, c.branch_id) AS ends_in
      FROM rental.taken t JOIN rental.contract c ON c.id = t.contract_id JOIN rental.hire h ON h.line_id = t.line_id AND h.unit_id = t.unit_id
     WHERE t.unit_id IS NOT NULL AND c.state IN ('WAITING', 'RESERVED', 'OUT') AND h.back_at IS NULL AND c.branch_id IS NOT NULL
    UNION ALL
    SELECT t.unit_id, t.during, NULL, t.block_id, NULL, b.to_branch_id FROM rental.taken t JOIN rental.block b ON b.id = t.block_id WHERE t.unit_id IS NOT NULL AND b.to_branch_id IS NOT NULL;

/* Where the unit is just before this moment; null when nobody says. */
CREATE FUNCTION rental.unit_place(unit uuid, at timestamptz, without uuid) RETURNS uuid LANGUAGE sql STABLE AS $$
    SELECT coalesce((SELECT m.ends_in FROM rental.unit_move m WHERE m.unit_id = unit AND lower(m.during) < at AND m.contract_id IS DISTINCT FROM without ORDER BY lower(m.during) DESC LIMIT 1),
                    (SELECT u.branch_id FROM rental.unit u WHERE u.id = unit));
$$;

/* Whether it stands where this rental begins, and ends where the next one begins. */
CREATE FUNCTION rental.unit_fits(unit uuid, starts timestamptz, ends timestamptz, from_branch uuid, to_branch uuid, without uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT from_branch IS NULL OR (coalesce(rental.unit_place(unit, starts, without) = from_branch, true)
       AND coalesce((SELECT m.starts_in = coalesce(to_branch, from_branch) FROM rental.unit_move m WHERE m.unit_id = unit AND lower(m.during) >= ends AND m.contract_id IS DISTINCT FROM without ORDER BY lower(m.during) LIMIT 1), true));
$$;
