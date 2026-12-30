-- Amounts are kept as they were typed, so 5 is shown as 5 and not as 5.000000.
ALTER TABLE repairs.settings ALTER COLUMN check_fee TYPE numeric USING trim_scale(check_fee);
ALTER TABLE repairs.fault ALTER COLUMN price TYPE numeric USING trim_scale(price);
ALTER TABLE repairs.fault_part ALTER COLUMN quantity TYPE numeric USING trim_scale(quantity), ALTER COLUMN price TYPE numeric USING trim_scale(price);
ALTER TABLE repairs.job ALTER COLUMN most TYPE numeric USING trim_scale(most), ALTER COLUMN worth TYPE numeric USING trim_scale(worth), ALTER COLUMN total TYPE numeric USING trim_scale(total), ALTER COLUMN agreed TYPE numeric USING trim_scale(agreed);
ALTER TABLE repairs.job_line ALTER COLUMN quantity TYPE numeric USING trim_scale(quantity), ALTER COLUMN price TYPE numeric USING trim_scale(price);
ALTER TABLE repairs.taken ALTER COLUMN quantity TYPE numeric USING trim_scale(quantity);
