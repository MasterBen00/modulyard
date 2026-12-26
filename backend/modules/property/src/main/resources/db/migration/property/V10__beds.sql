-- A bed in a shared room is a small unit of its own, with its own lease. A room with beds is not let as a whole any more.
ALTER TABLE property.unit DROP CONSTRAINT unit_kind_check;
ALTER TABLE property.unit ADD CONSTRAINT unit_kind_check CHECK (kind IN ('HOME', 'SHOP', 'OFFICE', 'PARKING', 'STORE', 'SHARED', 'BED'));
ALTER TABLE property.unit ADD COLUMN room_id uuid;
ALTER TABLE property.unit ADD FOREIGN KEY (company_id, room_id) REFERENCES property.unit (company_id, id);
ALTER TABLE property.unit ADD CONSTRAINT unit_bed_in_a_room CHECK ((kind = 'BED') = (room_id IS NOT NULL) AND room_id <> id);
CREATE INDEX ON property.unit (company_id, room_id) WHERE room_id IS NOT NULL;
CREATE FUNCTION property.divided(unit uuid) RETURNS boolean LANGUAGE sql STABLE AS $$ SELECT EXISTS (SELECT 1 FROM property.unit WHERE room_id = $1 AND archived_at IS NULL) $$;
