-- Cheques we got and cheques we gave. Between the day it changes hands and the day the bank pays, the money waits on an account of its own.
DO $$ DECLARE t record; BEGIN
    FOR t IN SELECT * FROM (VALUES ('cheque_in', 'invoice'), ('cheque_out', 'bill')) x(name, document) LOOP
        EXECUTE format($t$
            CREATE TABLE accounting.%1$I (
                id          uuid PRIMARY KEY DEFAULT uuidv7(),
                company_id  uuid    NOT NULL REFERENCES platform.company,
                number      text    NOT NULL,
                state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'WAITING', 'CLEARED', 'BOUNCED', 'CANCELLED')),
                contact_id  uuid    NOT NULL,
                cheque_no   text    NOT NULL CHECK (btrim(cheque_no) <> ''),
                bank_name   text,
                date        date    NOT NULL,
                cheque_date date    NOT NULL,
                amount      numeric NOT NULL CHECK (amount > 0),
                bank_id     uuid,
                cleared_on  date,
                note        text,
                entry_id    uuid,
                clear_entry_id uuid,
                UNIQUE (company_id, id),
                FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
                FOREIGN KEY (company_id, bank_id) REFERENCES accounting.account (company_id, id),
                FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id),
                FOREIGN KEY (company_id, clear_entry_id) REFERENCES accounting.entry (company_id, id),
                CHECK (state <> 'CLEARED' OR (cleared_on IS NOT NULL AND bank_id IS NOT NULL AND clear_entry_id IS NOT NULL)))$t$, t.name);
        EXECUTE format($t$
            CREATE TABLE accounting.%1$I (
                id          uuid PRIMARY KEY DEFAULT uuidv7(),
                company_id  uuid    NOT NULL REFERENCES platform.company,
                parent_id   uuid    NOT NULL,
                position    integer NOT NULL,
                document_id uuid    NOT NULL,
                amount      numeric NOT NULL,
                FOREIGN KEY (company_id, parent_id) REFERENCES accounting.%2$I (company_id, id),
                FOREIGN KEY (company_id, document_id) REFERENCES accounting.%3$I (company_id, id))$t$, t.name || '_line', t.name, t.document);
        EXECUTE format('CREATE INDEX ON accounting.%I (company_id, parent_id)', t.name || '_line');
        EXECUTE format('CREATE INDEX ON accounting.%I (company_id, state, cheque_date)', t.name);
        EXECUTE format('CREATE INDEX ON accounting.%I (company_id, contact_id)', t.name);
        EXECUTE format('CALL platform.make_record_table(%L)', 'accounting.' || t.name);
        EXECUTE format('CALL platform.protect_company_table(%L)', 'accounting.' || t.name);
        EXECUTE format('CALL platform.protect_company_table(%L)', 'accounting.' || t.name || '_line');
    END LOOP;
END $$;
-- A leaf of our own chequebook is used once. A cheque of somebody else may come back and be handed in again.
CREATE UNIQUE INDEX one_use_of_a_cheque ON accounting.cheque_out (company_id, bank_id, cheque_no) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX one_waiting_cheque ON accounting.cheque_in (company_id, contact_id, cheque_no) WHERE archived_at IS NULL AND state IN ('DRAFT', 'WAITING', 'CLEARED');
