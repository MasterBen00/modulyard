ALTER TABLE pos.shift ADD COLUMN settlement_revision bigint NOT NULL DEFAULT 0;

CREATE TABLE pos.shift_settlement (
    company_id   uuid        NOT NULL REFERENCES platform.company,
    shift_id     uuid        NOT NULL,
    revision     bigint      NOT NULL,
    amounts      jsonb       NOT NULL,
    explanation  text        NOT NULL,
    explained_by uuid        NOT NULL REFERENCES platform.app_user,
    explained_at timestamptz NOT NULL DEFAULT now(),
    review_note  text,
    reviewed_by  uuid        REFERENCES platform.app_user,
    reviewed_at  timestamptz,
    PRIMARY KEY (company_id, shift_id, revision),
    FOREIGN KEY (company_id, shift_id) REFERENCES pos.shift (company_id, id)
);
CALL platform.protect_company_table('pos.shift_settlement');

CREATE INDEX ON pos.shift_count (company_id, parent_id) WHERE counted IS NOT NULL;

CREATE VIEW pos.shift_settlement_amount WITH (security_invoker = true) AS
SELECT s.company_id, s.id AS shift_id, NULL::uuid AS method_id, 'Cash'::text AS name, s.expected, s.counted
FROM pos.shift s WHERE s.state = 'CLOSED'
UNION ALL
SELECT c.company_id, c.parent_id, c.method_id, m.name,
       coalesce((SELECT sum(p.amount) FROM pos.sale s
                 JOIN pos.payment p ON p.parent_id = s.id AND p.company_id = s.company_id
                 WHERE s.shift_id = c.parent_id AND s.company_id = c.company_id AND p.method_id = c.method_id), 0)
       + coalesce((SELECT sum(d.amount) FROM pos.deposit d
                   WHERE d.shift_id = c.parent_id AND d.company_id = c.company_id AND d.method_id = c.method_id), 0),
       c.counted
FROM pos.shift_count c
JOIN pos.method m ON m.id = c.method_id AND m.company_id = c.company_id
WHERE c.counted IS NOT NULL AND m.kind IN ('CARD', 'WALLET');
