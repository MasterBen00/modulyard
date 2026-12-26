-- A field of their own can count for some records only, such as the screen size of a phone, and it can be worked out from other numbers.
ALTER TABLE platform.custom_field ADD COLUMN only_field text, ADD COLUMN only_values text[] NOT NULL DEFAULT '{}', ADD COLUMN formula text,
    ADD CHECK ((only_field IS NULL) = (cardinality(only_values) = 0)), ADD CHECK (formula IS NULL OR kind IN ('WHOLE_NUMBER', 'DECIMAL', 'MONEY') AND NOT required);
