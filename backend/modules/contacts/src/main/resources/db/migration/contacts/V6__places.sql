-- Where an address is, for the map. Both or neither.
ALTER TABLE contacts.address ADD COLUMN lat numeric(9, 6) CHECK (lat BETWEEN -90 AND 90), ADD COLUMN lng numeric(9, 6) CHECK (lng BETWEEN -180 AND 180),
    ADD CHECK ((lat IS NULL) = (lng IS NULL));
