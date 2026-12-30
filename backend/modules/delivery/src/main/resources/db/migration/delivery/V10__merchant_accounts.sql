ALTER TABLE delivery.merchant ADD COLUMN settle_in_books boolean NOT NULL DEFAULT false;
ALTER TABLE delivery.handover ADD COLUMN entry_id uuid;
ALTER TABLE delivery.payout ADD COLUMN entry_id uuid;
ALTER TABLE delivery.claim ADD COLUMN entry_id uuid;
ALTER TABLE delivery.handover ADD FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id);
ALTER TABLE delivery.payout ADD FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id);
ALTER TABLE delivery.claim ADD FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id);

CREATE TABLE delivery.deposit_allocation (
    company_id uuid NOT NULL,
    handover_id uuid NOT NULL,
    job_id uuid NOT NULL,
    amount numeric NOT NULL CHECK (amount > 0),
    PRIMARY KEY (handover_id, job_id),
    FOREIGN KEY (company_id, handover_id) REFERENCES delivery.handover (company_id, id),
    FOREIGN KEY (company_id, job_id) REFERENCES delivery.job (company_id, id)
);
CREATE INDEX ON delivery.deposit_allocation (company_id, job_id);
CALL platform.protect_company_table('delivery.deposit_allocation');

ALTER TABLE delivery.payout_line ADD COLUMN adjustment boolean NOT NULL DEFAULT false;
ALTER TABLE delivery.payout_line ADD COLUMN cash_rate numeric;
ALTER TABLE delivery.payout_line DROP CONSTRAINT payout_line_company_id_job_id_key;
CREATE UNIQUE INDEX one_original_payout_line ON delivery.payout_line (company_id, job_id) WHERE NOT adjustment;
CREATE UNIQUE INDEX one_payout_line_per_parcel ON delivery.payout_line (company_id, parent_id, job_id);
CREATE INDEX ON delivery.payout_line (company_id, job_id);
