CALL platform.open_module_schema('storerooms');

CREATE EXTENSION IF NOT EXISTS btree_gist SCHEMA platform;

CREATE TABLE storerooms.house (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    name text NOT NULL, address text, online boolean NOT NULL DEFAULT false, pay_online boolean NOT NULL DEFAULT false, terms text,
    opens text NOT NULL DEFAULT '07:00', closes text NOT NULL DEFAULT '22:00', notice_days int NOT NULL DEFAULT 30 CHECK (notice_days BETWEEN 0 AND 365),
    rise_days int NOT NULL DEFAULT 30 CHECK (rise_days BETWEEN 1 AND 365), reminder_days int NOT NULL DEFAULT 3, block_days int NOT NULL DEFAULT 14, warning_days int NOT NULL DEFAULT 28,
    late_days int NOT NULL DEFAULT 7 CHECK (late_days BETWEEN 0 AND 365), late_fee numeric NOT NULL DEFAULT 0 CHECK (late_fee >= 0),
    cover_basic numeric NOT NULL DEFAULT 0 CHECK (cover_basic BETWEEN 0 AND 100), cover_extended numeric NOT NULL DEFAULT 0 CHECK (cover_extended BETWEEN 0 AND 100), tax_group_id uuid,
    gate_key text NOT NULL DEFAULT replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', ''), CHECK (0 <= reminder_days AND reminder_days <= block_days AND block_days <= warning_days AND warning_days <= 365)
);
CREATE TABLE storerooms.floor (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    name text NOT NULL, house_id uuid NOT NULL, FOREIGN KEY (company_id, house_id) REFERENCES storerooms.house (company_id, id)
);
CREATE TABLE storerooms.room (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    name text NOT NULL, floor_id uuid NOT NULL, kind text NOT NULL, size text NOT NULL, area numeric NOT NULL CHECK (area > 0), price numeric NOT NULL CHECK (price >= 0),
    deposit numeric NOT NULL DEFAULT 0 CHECK (deposit >= 0), features text[] NOT NULL DEFAULT '{}', grid_row int NOT NULL DEFAULT 1 CHECK (grid_row BETWEEN 1 AND 100),
    grid_column int NOT NULL DEFAULT 1 CHECK (grid_column BETWEEN 1 AND 12), out_of_use boolean NOT NULL DEFAULT false, FOREIGN KEY (company_id, floor_id) REFERENCES storerooms.floor (company_id, id)
);
CREATE TABLE storerooms.contract (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    name text NOT NULL, contact_id uuid NOT NULL, house_id uuid NOT NULL, starts_on date NOT NULL, ends_on date CHECK (ends_on > starts_on),
    state text NOT NULL CHECK (state IN ('HELD','ACTIVE','ENDED','EXPIRED')), price numeric NOT NULL CHECK (price >= 0), deposit numeric NOT NULL CHECK (deposit >= 0),
    taken numeric NOT NULL DEFAULT 0 CHECK (taken >= 0), used numeric NOT NULL DEFAULT 0 CHECK (used >= 0), held numeric NOT NULL DEFAULT 0 CHECK (held >= 0 AND held <= taken - used), months int NOT NULL CHECK (months IN (1,3,12)),
    discount numeric NOT NULL CHECK (discount BETWEEN 0 AND 100), discount_months int NOT NULL CHECK (discount_months BETWEEN 0 AND 24),
    notice_days int NOT NULL, insurance text NOT NULL, goods_value numeric NOT NULL CHECK (goods_value >= 0), email text, phone text, terms text NOT NULL, signature text NOT NULL,
    second_name text, second_email text, signed_at timestamptz NOT NULL DEFAULT now(), expires_at timestamptz, paid_hold boolean NOT NULL DEFAULT false,
    key uuid NOT NULL DEFAULT gen_random_uuid(), request_key uuid, inspection text, billed_on date,
    UNIQUE (company_id, key), UNIQUE (company_id, request_key), FOREIGN KEY (company_id, house_id) REFERENCES storerooms.house (company_id, id), FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE storerooms.stay (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    contract_id uuid NOT NULL, room_id uuid NOT NULL, from_on date NOT NULL, until_on date CHECK (until_on > from_on), live boolean NOT NULL DEFAULT true,
    price numeric NOT NULL CHECK (price >= 0), FOREIGN KEY (company_id, contract_id) REFERENCES storerooms.contract (company_id, id), FOREIGN KEY (company_id, room_id) REFERENCES storerooms.room (company_id, id),
    EXCLUDE USING gist (company_id WITH =, room_id WITH =, daterange(from_on, until_on, '[)') WITH &&) WHERE (live)
);
CREATE TABLE storerooms.price_change (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    contract_id uuid NOT NULL, starts_on date NOT NULL, price numeric NOT NULL CHECK (price >= 0), told_on date NOT NULL,
    UNIQUE (company_id, contract_id, starts_on), FOREIGN KEY (company_id, contract_id) REFERENCES storerooms.contract (company_id, id)
);
CREATE TABLE storerooms.bill_run (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    name text NOT NULL, on_date date NOT NULL, invoice_count int NOT NULL DEFAULT 0, UNIQUE (company_id, on_date)
);
CREATE TABLE storerooms.debt_step (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    contract_id uuid NOT NULL, invoice_id uuid NOT NULL, step text NOT NULL CHECK (step IN ('REMINDER','BLOCK','WARNING','LIEN','CLEAR')), on_date date NOT NULL, proof text,
    UNIQUE (company_id, contract_id, invoice_id, step), FOREIGN KEY (company_id, contract_id) REFERENCES storerooms.contract (company_id, id), FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id)
);
CREATE TABLE storerooms.access_pass (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    house_id uuid NOT NULL, contract_id uuid NOT NULL, person text NOT NULL, code text NOT NULL, disabled boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, house_id, code), UNIQUE (company_id, contract_id, person), FOREIGN KEY (company_id, house_id) REFERENCES storerooms.house (company_id, id), FOREIGN KEY (company_id, contract_id) REFERENCES storerooms.contract (company_id, id)
);
CREATE TABLE storerooms.gate_log (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    house_id uuid NOT NULL, pass_id uuid, asked_at timestamptz NOT NULL DEFAULT now(), nonce uuid NOT NULL, allowed boolean NOT NULL DEFAULT false,
    UNIQUE (company_id, house_id, nonce), FOREIGN KEY (company_id, house_id) REFERENCES storerooms.house (company_id, id), FOREIGN KEY (company_id, pass_id) REFERENCES storerooms.access_pass (company_id, id)
);
CREATE TABLE storerooms.goods (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    name text NOT NULL, contract_id uuid NOT NULL, description text NOT NULL, quantity int NOT NULL CHECK (quantity > 0), remaining int NOT NULL CHECK (remaining BETWEEN 0 AND quantity),
    place text NOT NULL, received_on date NOT NULL, monthly numeric NOT NULL CHECK (monthly >= 0), movement numeric NOT NULL CHECK (movement >= 0),
    UNIQUE (company_id, name), FOREIGN KEY (company_id, contract_id) REFERENCES storerooms.contract (company_id, id)
);
CREATE TABLE storerooms.store_order (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    name text NOT NULL, goods_id uuid NOT NULL, quantity int NOT NULL CHECK (quantity > 0), kind text NOT NULL CHECK (kind IN ('RETURN','DESTROY')),
    state text NOT NULL DEFAULT 'ASKED' CHECK (state IN ('ASKED','DONE','CANCELLED')), asked_on date NOT NULL, done_on date, certificate text, note text,
    UNIQUE (company_id, name), FOREIGN KEY (company_id, goods_id) REFERENCES storerooms.goods (company_id, id)
);
CREATE TABLE storerooms.waiting (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    name text NOT NULL, house_id uuid NOT NULL, size text NOT NULL, email text NOT NULL, asked_at timestamptz NOT NULL DEFAULT now(), offered_at timestamptz, phone text, FOREIGN KEY (company_id, house_id) REFERENCES storerooms.house (company_id, id)
);
CREATE TABLE storerooms.round (
    id uuid PRIMARY KEY DEFAULT uuidv7(), company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    name text NOT NULL, room_id uuid NOT NULL, due_on date NOT NULL, done_on date, note text, FOREIGN KEY (company_id, room_id) REFERENCES storerooms.room (company_id, id)
);
-- What was taken as a deposit, used for bills and given back. Each one is an entry in the books.
CREATE TABLE storerooms.deposit_move (
    id uuid PRIMARY KEY, company_id uuid NOT NULL REFERENCES platform.company, UNIQUE (company_id, id),
    contract_id uuid NOT NULL, entry_id uuid NOT NULL, kind text NOT NULL CHECK (kind IN ('TAKEN','USED','BACK')), amount numeric NOT NULL CHECK (amount > 0), on_date date NOT NULL,
    FOREIGN KEY (company_id, contract_id) REFERENCES storerooms.contract (company_id, id), FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE UNIQUE INDEX storerooms_contract_number ON storerooms.contract (company_id, name);

DO $$ DECLARE t text; BEGIN
    FOREACH t IN ARRAY ARRAY['house', 'floor', 'room', 'contract', 'bill_run', 'goods', 'store_order', 'waiting', 'round'] LOOP
        EXECUTE format('CALL platform.make_record_table(%L)', 'storerooms.' || t);
    END LOOP;
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = 'storerooms' AND tablename <> 'flyway_schema_history' LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'storerooms.' || t);
    END LOOP;
END $$;

CREATE INDEX ON storerooms.floor (company_id, house_id);
CREATE INDEX ON storerooms.room (company_id, floor_id);
CREATE INDEX ON storerooms.contract (company_id, contact_id);
CREATE INDEX ON storerooms.contract (company_id, house_id);
CREATE INDEX ON storerooms.contract (company_id, billed_on) WHERE state = 'ACTIVE';
CREATE INDEX ON storerooms.stay (company_id, contract_id, from_on);
CREATE INDEX ON storerooms.stay (company_id, room_id);
CREATE INDEX ON storerooms.debt_step (company_id, invoice_id);
CREATE INDEX ON storerooms.gate_log (company_id, pass_id);
CREATE INDEX ON storerooms.goods (company_id, contract_id);
CREATE INDEX ON storerooms.store_order (company_id, goods_id, state);
CREATE INDEX ON storerooms.waiting (company_id, house_id, size, asked_at);
CREATE INDEX ON storerooms.round (company_id, room_id);
CREATE INDEX ON storerooms.deposit_move (company_id, contract_id);
CREATE INDEX ON storerooms.deposit_move (company_id, entry_id);
CREATE INDEX ON storerooms.price_change (company_id, contract_id, starts_on);
CREATE INDEX ON storerooms.house (company_id, tax_group_id);
