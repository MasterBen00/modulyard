-- The menu that guests open with the code on their table, and what they ask for.
ALTER TABLE pos.settings ADD COLUMN menu text NOT NULL DEFAULT 'OFF' CHECK (menu IN ('OFF', 'READ', 'ORDER'));
ALTER TABLE pos.dining_table ADD COLUMN menu_key text UNIQUE;

CREATE TABLE pos.menu_part (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    place      integer NOT NULL DEFAULT 0,
    about      text,
    UNIQUE (company_id, id)
);
CREATE TABLE pos.menu_dish (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    item_id    uuid    NOT NULL,
    about      text,
    contains   text,
    sold_out   boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES pos.menu_part (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CREATE INDEX ON pos.menu_dish (company_id, parent_id);
CALL platform.make_record_table('pos.menu_part');

CREATE TABLE pos.guest_ask (
    id          uuid PRIMARY KEY, -- made by the guest's phone, so asking again after a lost connection counts once
    company_id  uuid        NOT NULL REFERENCES platform.company,
    table_id    uuid        NOT NULL,
    kind        text        NOT NULL CHECK (kind IN ('ORDER', 'HELP', 'BILL')),
    state       text        NOT NULL DEFAULT 'NEW' CHECK (state IN ('NEW', 'TAKEN', 'REFUSED')),
    dishes      jsonb       NOT NULL DEFAULT '[]',
    note        text,
    asked_at    timestamptz NOT NULL DEFAULT now(),
    answered_at timestamptz,
    FOREIGN KEY (company_id, table_id) REFERENCES pos.dining_table (company_id, id)
);
CREATE INDEX ON pos.guest_ask (company_id, asked_at);
DO $$
DECLARE name text;
BEGIN
    FOREACH name IN ARRAY ARRAY['menu_part', 'menu_dish', 'guest_ask'] LOOP
        EXECUTE format('CALL platform.protect_company_table(%L)', 'pos.' || name);
    END LOOP;
END $$;
