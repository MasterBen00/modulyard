-- With a sample only some pieces are looked at: how many, and how many of them may be bad, follows from the size of the lot.
ALTER TABLE manufacturing.quality_plan ADD COLUMN sample text NOT NULL DEFAULT 'ALL' CHECK (sample IN ('ALL', 'A065', 'A100', 'A150', 'A250', 'A400', 'A650'));
ALTER TABLE manufacturing.quality_check ADD COLUMN sample_size integer CHECK (sample_size > 0);
ALTER TABLE manufacturing.quality_check ADD COLUMN most_bad integer CHECK (most_bad >= 0);
ALTER TABLE manufacturing.quality_check ADD COLUMN found_bad integer CHECK (found_bad >= 0);
