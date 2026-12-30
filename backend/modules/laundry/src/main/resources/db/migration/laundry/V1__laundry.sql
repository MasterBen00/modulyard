CALL platform.open_module_schema('laundry');

CREATE TABLE laundry.settings (
    company_id uuid PRIMARY KEY REFERENCES platform.company, booking_key uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(), walk_in_id uuid,
    days int[] NOT NULL DEFAULT '{1,2,3,4,5,6}', closed date[] NOT NULL DEFAULT '{}', pieces_a_day int NOT NULL DEFAULT 100 CHECK (pieces_a_day > 0),
    lead_days int NOT NULL DEFAULT 2, express_percent numeric NOT NULL DEFAULT 50, steps text[] NOT NULL DEFAULT '{Sorted,Washed,Dried,Ironed,Checked,Packed}',
    booking_open boolean NOT NULL DEFAULT false, reminder_days int NOT NULL DEFAULT 7, storage_text text, texts boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, walk_in_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE laundry.rate (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL,
    service text NOT NULL CHECK (service IN ('WASH','DRY_CLEAN','IRON','REPAIR')), unit text NOT NULL CHECK (unit IN ('PIECE','KG')),
    starts_on date NOT NULL, minimum numeric NOT NULL CHECK (minimum >= 0), price numeric NOT NULL CHECK (price >= 0),
    item_id uuid, UNIQUE (company_id,id), FOREIGN KEY (company_id,item_id) REFERENCES catalogue.item (company_id,id)
);
CREATE TABLE laundry.ticket (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, public_key uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    request_id uuid NOT NULL DEFAULT gen_random_uuid(), number text NOT NULL, contact_id uuid NOT NULL, walk_in boolean NOT NULL DEFAULT false, account_sale boolean NOT NULL DEFAULT false,
    taken_on date NOT NULL, promised_on date NOT NULL, piece_count int NOT NULL CHECK (piece_count > 0), steps text[] NOT NULL DEFAULT '{}', express boolean NOT NULL,
    state text NOT NULL CHECK (state IN ('WORK','READY','PART','OUT','CANCELLED')), total numeric NOT NULL CHECK (total >= 0), note text,
    ready_on date, reminded_on date, ready_told boolean NOT NULL DEFAULT false,
    UNIQUE (company_id,id), UNIQUE (company_id,request_id), UNIQUE (company_id,number), FOREIGN KEY (company_id,contact_id) REFERENCES contacts.contact (company_id,id)
);
CREATE TABLE laundry.prepaid (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    request_id uuid NOT NULL DEFAULT gen_random_uuid(), name text NOT NULL, contact_id uuid NOT NULL, rate_id uuid NOT NULL,
    original_count int NOT NULL CHECK (original_count > 0), remaining int NOT NULL CHECK (remaining BETWEEN 0 AND original_count),
    expires_on date NOT NULL, price numeric NOT NULL CHECK (price > 0), invoice_id uuid, payment_id uuid,
    UNIQUE (company_id,id), UNIQUE (company_id,request_id),
    FOREIGN KEY (company_id,contact_id) REFERENCES contacts.contact (company_id,id),
    FOREIGN KEY (company_id,rate_id) REFERENCES laundry.rate (company_id,id),
    FOREIGN KEY (company_id,invoice_id) REFERENCES accounting.invoice (company_id,id),
    FOREIGN KEY (company_id,payment_id) REFERENCES accounting.receipt (company_id,id)
);
CREATE TABLE laundry.piece (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    ticket_id uuid NOT NULL, rate_id uuid NOT NULL, prepaid_id uuid, tag text NOT NULL, name text NOT NULL, service text NOT NULL,
    quantity numeric NOT NULL CHECK (quantity > 0), amount numeric NOT NULL CHECK (amount >= 0), colour text, brand text, stains text, damage text, photo uuid,
    declared_value numeric NOT NULL CHECK (declared_value >= 0), wishes text[], no_tumble boolean NOT NULL, no_bleach boolean NOT NULL, no_chemicals text[], max_heat int,
    progress int NOT NULL DEFAULT 0 CHECK (progress >= 0), step text NOT NULL DEFAULT 'Received',
    place text, handed_out boolean NOT NULL DEFAULT false, missing boolean NOT NULL DEFAULT false, written_off boolean NOT NULL DEFAULT false,
    UNIQUE (company_id,id), UNIQUE (company_id,tag),
    FOREIGN KEY (company_id,ticket_id) REFERENCES laundry.ticket (company_id,id),
    FOREIGN KEY (company_id,rate_id) REFERENCES laundry.rate (company_id,id),
    FOREIGN KEY (company_id,prepaid_id) REFERENCES laundry.prepaid (company_id,id)
);
CREATE TABLE laundry.program (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL, machine text NOT NULL,
    heat int NOT NULL CHECK (heat BETWEEN 0 AND 120), tumble boolean NOT NULL DEFAULT false, bleach boolean NOT NULL DEFAULT false, chemical text,
    UNIQUE (company_id,id)
);
CREATE TABLE laundry.load (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, request_id uuid NOT NULL DEFAULT gen_random_uuid(), program_id uuid NOT NULL,
    name text NOT NULL, machine text NOT NULL, heat int NOT NULL, checked_heat int, tumble boolean NOT NULL, bleach boolean NOT NULL, chemical text,
    started_at timestamptz NOT NULL DEFAULT now(), finished_at timestamptz, UNIQUE (company_id,id), UNIQUE (company_id,request_id),
    FOREIGN KEY (company_id,program_id) REFERENCES laundry.program (company_id,id)
);
CREATE TABLE laundry.load_piece (
    company_id uuid NOT NULL REFERENCES platform.company, load_id uuid NOT NULL, piece_id uuid NOT NULL,
    PRIMARY KEY (company_id,load_id,piece_id),
    FOREIGN KEY (company_id,load_id) REFERENCES laundry.load (company_id,id),
    FOREIGN KEY (company_id,piece_id) REFERENCES laundry.piece (company_id,id)
);
CREATE TABLE laundry.piece_event (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, piece_id uuid NOT NULL,
    verb text NOT NULL, detail text, person text, person_id uuid REFERENCES platform.app_user, happened_at timestamptz NOT NULL DEFAULT now(), on_date date NOT NULL,
    FOREIGN KEY (company_id,piece_id) REFERENCES laundry.piece (company_id,id)
);
CREATE TABLE laundry.claim (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company,
    piece_id uuid NOT NULL, name text NOT NULL, kind text NOT NULL CHECK (kind IN ('DAMAGE','LOSS')), reason text NOT NULL, opened_on date NOT NULL,
    value numeric NOT NULL CHECK (value >= 0), decision text NOT NULL CHECK (decision IN ('OPEN','DECLINED','CREDIT','PAID')), decision_note text,
    award numeric CHECK (award > 0), decided_on date, entry_id uuid, credit_id uuid, UNIQUE (company_id,id), UNIQUE (company_id,piece_id),
    FOREIGN KEY (company_id,piece_id) REFERENCES laundry.piece (company_id,id),
    FOREIGN KEY (company_id,entry_id) REFERENCES accounting.entry (company_id,id),
    FOREIGN KEY (company_id,credit_id) REFERENCES accounting.invoice (company_id,id)
);
CREATE TABLE laundry.window (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL, weekday int NOT NULL CHECK (weekday BETWEEN 1 AND 7),
    starts_at text NOT NULL, ends_at text NOT NULL CHECK (ends_at > starts_at), capacity int NOT NULL CHECK (capacity BETWEEN 1 AND 100), UNIQUE (company_id,id)
);
CREATE TABLE laundry.round (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, request_id uuid NOT NULL DEFAULT gen_random_uuid(),
    number text NOT NULL, on_date date NOT NULL, driver text NOT NULL, UNIQUE (company_id,id), UNIQUE (company_id,request_id), UNIQUE (company_id,number)
);
CREATE TABLE laundry.stop (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, request_id uuid NOT NULL DEFAULT gen_random_uuid(),
    round_id uuid, window_id uuid, ticket_id uuid, repeat_of uuid, weekly boolean NOT NULL DEFAULT false, on_date date NOT NULL,
    name text NOT NULL, address text NOT NULL, phone text, email text, window_name text, kind text NOT NULL CHECK (kind IN ('COLLECT','DELIVER')),
    state text NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING','DONE','MISSED','CANCELLED')), bags int CHECK (bags >= 0), photo uuid,
    signature text, note text, done_at timestamptz,
    UNIQUE (company_id,id), UNIQUE (company_id,request_id), UNIQUE (company_id,repeat_of,on_date),
    FOREIGN KEY (company_id,round_id) REFERENCES laundry.round (company_id,id),
    FOREIGN KEY (company_id,window_id) REFERENCES laundry.window (company_id,id),
    FOREIGN KEY (company_id,ticket_id) REFERENCES laundry.ticket (company_id,id),
    FOREIGN KEY (company_id,repeat_of) REFERENCES laundry.stop (company_id,id)
);
CREATE TABLE laundry.contract (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, name text NOT NULL,
    contact_id uuid NOT NULL, item_id uuid, unit text NOT NULL CHECK (unit IN ('PIECE','KG')), price numeric NOT NULL CHECK (price >= 0),
    rented boolean NOT NULL DEFAULT false, rent numeric NOT NULL DEFAULT 0 CHECK (rent >= 0), loss_price numeric NOT NULL DEFAULT 0 CHECK (loss_price >= 0),
    weekday int NOT NULL CHECK (weekday BETWEEN 1 AND 7), starts_on date NOT NULL, ends_on date CHECK (ends_on >= starts_on),
    opening_stock numeric NOT NULL DEFAULT 0 CHECK (opening_stock >= 0), UNIQUE (company_id,id),
    FOREIGN KEY (company_id,contact_id) REFERENCES contacts.contact (company_id,id),
    FOREIGN KEY (company_id,item_id) REFERENCES catalogue.item (company_id,id)
);
CREATE TABLE laundry.linen (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, number text NOT NULL,
    contract_id uuid NOT NULL, item_id uuid, on_date date NOT NULL, dirty numeric NOT NULL CHECK (dirty >= 0), clean numeric NOT NULL CHECK (clean >= 0),
    shrinkage numeric NOT NULL CHECK (shrinkage >= 0), service_amount numeric NOT NULL, rent_amount numeric NOT NULL, loss_amount numeric NOT NULL, note text,
    UNIQUE (company_id,id), UNIQUE (company_id,number), UNIQUE (company_id,contract_id,on_date),
    FOREIGN KEY (company_id,contract_id) REFERENCES laundry.contract (company_id,id),
    FOREIGN KEY (company_id,item_id) REFERENCES catalogue.item (company_id,id)
);
CREATE TABLE laundry.linen_month (
    company_id uuid NOT NULL REFERENCES platform.company, contract_id uuid NOT NULL, month date NOT NULL, invoice_id uuid NOT NULL,
    PRIMARY KEY (company_id,contract_id,month), UNIQUE (company_id,invoice_id),
    FOREIGN KEY (company_id,contract_id) REFERENCES laundry.contract (company_id,id),
    FOREIGN KEY (company_id,invoice_id) REFERENCES accounting.invoice (company_id,id)
);

DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['rate','ticket','prepaid','piece','program','load','claim','window','round','stop','contract','linen'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'laundry.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'laundry' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'laundry.' || t);
    END LOOP;
END $$;
CREATE UNIQUE INDEX laundry_rate_band ON laundry.rate (company_id,lower(name),service,unit,starts_on,minimum) WHERE archived_at IS NULL;
CREATE UNIQUE INDEX laundry_place_occupied ON laundry.piece (company_id,lower(place)) WHERE place IS NOT NULL AND NOT handed_out;
CREATE UNIQUE INDEX laundry_machine_in_use ON laundry.load (company_id,lower(machine)) WHERE finished_at IS NULL;
CREATE INDEX ON laundry.settings (company_id,walk_in_id);
CREATE INDEX ON laundry.rate (company_id,item_id);
CREATE INDEX ON laundry.ticket (company_id,contact_id);
CREATE INDEX ON laundry.ticket (company_id,promised_on);
CREATE INDEX ON laundry.prepaid (company_id,contact_id);
CREATE INDEX ON laundry.prepaid (company_id,rate_id);
CREATE INDEX ON laundry.prepaid (company_id,invoice_id);
CREATE INDEX ON laundry.prepaid (company_id,payment_id);
CREATE INDEX ON laundry.piece (company_id,ticket_id);
CREATE INDEX ON laundry.piece (company_id,rate_id);
CREATE INDEX ON laundry.piece (company_id,prepaid_id);
CREATE INDEX ON laundry.load (company_id,program_id);
CREATE INDEX ON laundry.load_piece (company_id,piece_id);
CREATE INDEX ON laundry.piece_event (company_id,piece_id);
CREATE INDEX ON laundry.piece_event (person_id);
CREATE INDEX ON laundry.claim (company_id,entry_id);
CREATE INDEX ON laundry.claim (company_id,credit_id);
CREATE INDEX ON laundry.stop (company_id,round_id);
CREATE INDEX ON laundry.stop (company_id,window_id,on_date);
CREATE INDEX ON laundry.stop (company_id,ticket_id);
CREATE INDEX ON laundry.contract (company_id,contact_id);
CREATE INDEX ON laundry.contract (company_id,item_id);
CREATE INDEX ON laundry.linen (company_id,item_id);
