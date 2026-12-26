-- Levels and rewards for regular customers, and points that end.
ALTER TABLE pos.settings ADD COLUMN point_months integer CHECK (point_months BETWEEN 1 AND 120);
CREATE TABLE pos.loyalty_level (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    spent      numeric NOT NULL CHECK (spent >= 0), -- at tills in the last 12 months
    times      numeric NOT NULL DEFAULT 1 CHECK (times BETWEEN 1 AND 10),
    benefit    text,
    UNIQUE (company_id, id)
);
CREATE TABLE pos.loyalty_reward (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    name       text    NOT NULL CHECK (btrim(name) <> ''),
    points     integer NOT NULL CHECK (points BETWEEN 1 AND 10000000),
    note       text,
    open       boolean NOT NULL DEFAULT true,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('pos.loyalty_level');
CALL platform.make_record_table('pos.loyalty_reward');
CALL platform.protect_company_table('pos.loyalty_level');
CALL platform.protect_company_table('pos.loyalty_reward');
ALTER TABLE pos.point ALTER COLUMN sale_id DROP NOT NULL,
    ADD COLUMN kind text NOT NULL DEFAULT 'SALE' CHECK (kind IN ('SALE', 'REWARD', 'EXPIRED', 'HAND')),
    ADD COLUMN about text,
    ADD COLUMN times numeric NOT NULL DEFAULT 1,
    ADD COLUMN user_id uuid REFERENCES platform.app_user,
    ADD COLUMN at timestamptz NOT NULL DEFAULT now(),
    ADD CONSTRAINT point_sale CHECK ((kind = 'SALE') = (sale_id IS NOT NULL));

-- Where tables stand in the room, as a part of its width and height.
ALTER TABLE pos.dining_table ADD COLUMN shape text NOT NULL DEFAULT 'SQUARE' CHECK (shape IN ('SQUARE', 'ROUND', 'LONG')),
    ADD COLUMN left_at numeric CHECK (left_at BETWEEN 0 AND 100),
    ADD COLUMN top_at numeric CHECK (top_at BETWEEN 0 AND 100),
    ADD CONSTRAINT table_stands CHECK ((left_at IS NULL) = (top_at IS NULL));
