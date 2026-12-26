-- New companies start blue. A company still on the old starting colour never chose it, so it follows.
ALTER TABLE platform.company ALTER COLUMN brand_color SET DEFAULT '#2059eb';
UPDATE platform.company SET brand_color = '#2059eb' WHERE brand_color = '#1f6f54';
