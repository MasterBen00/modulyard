-- One list for a product with variants. Its rules say what each variant takes, and each variant gets its own list from it.
ALTER TABLE manufacturing.material_line ADD COLUMN only_for text[], ADD COLUMN same_variant boolean NOT NULL DEFAULT false;
ALTER TABLE manufacturing.material_step ADD COLUMN only_for text[];
ALTER TABLE manufacturing.material_list ADD COLUMN from_list_id uuid, ADD FOREIGN KEY (company_id, from_list_id) REFERENCES manufacturing.material_list (company_id, id);
CREATE INDEX ON manufacturing.material_list (company_id, from_list_id) WHERE from_list_id IS NOT NULL;
