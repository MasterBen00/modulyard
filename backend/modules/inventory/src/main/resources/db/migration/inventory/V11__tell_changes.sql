/* Whoever follows the items hears when there is more or less of them. */
CREATE FUNCTION inventory.stock_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN PERFORM catalogue.note_change(OLD.company_id, OLD.item_id);
    ELSE PERFORM catalogue.note_change(NEW.company_id, NEW.item_id); END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER note_new AFTER INSERT OR DELETE ON inventory.stock FOR EACH ROW EXECUTE FUNCTION inventory.stock_changed();
CREATE TRIGGER note_change AFTER UPDATE ON inventory.stock FOR EACH ROW WHEN (OLD.quantity <> NEW.quantity OR OLD.reserved <> NEW.reserved OR OLD.location_id <> NEW.location_id) EXECUTE FUNCTION inventory.stock_changed();
CREATE TRIGGER note_change AFTER UPDATE ON inventory.lot FOR EACH ROW WHEN (OLD.state <> NEW.state) EXECUTE FUNCTION inventory.stock_changed();
