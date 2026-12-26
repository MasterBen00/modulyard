-- Some taxes on purchases become part of the cost, because they cannot be claimed back.
ALTER TABLE catalogue.tax_group ADD COLUMN not_claimable boolean NOT NULL DEFAULT false;
