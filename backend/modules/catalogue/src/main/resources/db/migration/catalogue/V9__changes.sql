/* Companies whose changes to items, prices and stock somebody follows, such as the online store. Without a row here nothing is noted. */
CREATE TABLE catalogue.follow (company_id uuid PRIMARY KEY REFERENCES platform.company);

/* What changed and still has to be looked at. An empty item means all of them. Slow ones wait until the others are done. */
CREATE TABLE catalogue.change (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    item_id    uuid,
    slow       boolean NOT NULL DEFAULT false
);
CREATE INDEX ON catalogue.change (company_id, slow, id);
CALL platform.protect_company_table('catalogue.follow');
CALL platform.protect_company_table('catalogue.change');
CREATE POLICY worker_reads ON catalogue.change FOR SELECT USING (current_setting('modulyard.worker', true) = 'on');

CREATE FUNCTION catalogue.note_change(company uuid, item uuid) RETURNS void LANGUAGE sql AS $$
    INSERT INTO catalogue.change (company_id, item_id) SELECT company, item WHERE EXISTS (SELECT 1 FROM catalogue.follow f WHERE f.company_id = company)
$$;

CREATE FUNCTION catalogue.item_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM catalogue.note_change(NEW.company_id, NEW.id);
    RETURN NULL;
END $$;
CREATE TRIGGER note_new AFTER INSERT ON catalogue.item FOR EACH ROW EXECUTE FUNCTION catalogue.item_changed();
CREATE TRIGGER note_change AFTER UPDATE ON catalogue.item FOR EACH ROW WHEN (OLD.* IS DISTINCT FROM NEW.*) EXECUTE FUNCTION catalogue.item_changed();

CREATE FUNCTION catalogue.rule_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN PERFORM catalogue.note_change(OLD.company_id, OLD.item_id); END IF;
    IF TG_OP <> 'DELETE' THEN PERFORM catalogue.note_change(NEW.company_id, NEW.item_id); END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER note_change AFTER INSERT OR UPDATE OR DELETE ON catalogue.price_rule FOR EACH ROW EXECUTE FUNCTION catalogue.rule_changed();

/* A list, a category or a brand can matter to every item. */
CREATE FUNCTION catalogue.all_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM catalogue.note_change(NEW.company_id, NULL);
    RETURN NULL;
END $$;
CREATE TRIGGER note_change AFTER UPDATE ON catalogue.price_list FOR EACH ROW WHEN (OLD.* IS DISTINCT FROM NEW.*) EXECUTE FUNCTION catalogue.all_changed();
CREATE TRIGGER note_change AFTER UPDATE ON catalogue.category FOR EACH ROW WHEN (OLD.* IS DISTINCT FROM NEW.*) EXECUTE FUNCTION catalogue.all_changed();
CREATE TRIGGER note_change AFTER UPDATE ON catalogue.brand FOR EACH ROW WHEN (OLD.* IS DISTINCT FROM NEW.*) EXECUTE FUNCTION catalogue.all_changed();
