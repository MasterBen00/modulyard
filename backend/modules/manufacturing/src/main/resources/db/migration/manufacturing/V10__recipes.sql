-- Food and chemicals are made in batches: a kettle holds only so much, and what comes out keeps only so long.
ALTER TABLE manufacturing.material_list ADD COLUMN batch_least numeric CHECK (batch_least > 0), ADD COLUMN batch_most numeric CHECK (batch_most > 0), ADD COLUMN keeps_days integer CHECK (keeps_days BETWEEN 1 AND 36500), ADD CHECK (batch_least <= batch_most);

-- What a label has to say about an ingredient. Grams are in 100 g of it.
CREATE TABLE manufacturing.ingredient (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    item_id      uuid    NOT NULL,
    label        text    NOT NULL CHECK (btrim(label) <> ''),
    grams        numeric NOT NULL CHECK (grams > 0),
    packaging    boolean NOT NULL DEFAULT false,
    allergens    text[],
    hazards      text[],
    fat          numeric CHECK (fat BETWEEN 0 AND 100),
    saturates    numeric CHECK (saturates BETWEEN 0 AND 100),
    carbohydrate numeric CHECK (carbohydrate BETWEEN 0 AND 100),
    sugars       numeric CHECK (sugars BETWEEN 0 AND 100),
    fibre        numeric CHECK (fibre BETWEEN 0 AND 100),
    protein      numeric CHECK (protein BETWEEN 0 AND 100),
    salt         numeric CHECK (salt BETWEEN 0 AND 100),
    alcohol      numeric CHECK (alcohol BETWEEN 0 AND 100),
    UNIQUE (company_id, id),
    UNIQUE (company_id, item_id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.make_record_table('manufacturing.ingredient');
CALL platform.protect_company_table('manufacturing.ingredient');
