-- How a company arranges the form of a kind of record: headings and fields in order.
CREATE TABLE platform.form_layout (
    company_id  uuid        NOT NULL REFERENCES platform.company,
    record_type text        NOT NULL,
    places      jsonb       NOT NULL CHECK (jsonb_typeof(places) = 'array'),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, record_type)
);
CALL platform.protect_company_table('platform.form_layout');
