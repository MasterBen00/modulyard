-- Light, dark, or as each visitor's device is set.
ALTER TABLE website.site ADD COLUMN look text NOT NULL DEFAULT 'LIGHT' CHECK (look IN ('LIGHT', 'DARK', 'DEVICE'));
ALTER TABLE website.other_site ADD COLUMN look text NOT NULL DEFAULT 'LIGHT' CHECK (look IN ('LIGHT', 'DARK', 'DEVICE'));
