-- Logos, colours, letters, pictures and sentences everybody should use the same way. Files hang on the record.
CREATE TABLE marketing.brand_asset (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    kind       text NOT NULL CHECK (kind IN ('LOGO', 'COLOUR', 'FONT', 'PICTURE', 'VIDEO', 'TEXT')),
    value      text,
    rules      text,
    source     text,
    use_until  date,
    UNIQUE (company_id, id),
    CHECK (kind <> 'COLOUR' OR value ~ '^#[0-9a-fA-F]{6}$')
);
CALL platform.make_record_table('marketing.brand_asset');
CALL platform.protect_company_table('marketing.brand_asset');
