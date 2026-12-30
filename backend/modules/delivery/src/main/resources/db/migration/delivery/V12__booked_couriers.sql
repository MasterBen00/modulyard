-- A parcel booked through a connected courier service. The label, the number and what the courier says come from that service.
ALTER TABLE delivery.consignment
    ADD COLUMN booked    text CHECK (booked IN ('ASKED', 'BOOKED', 'CANCELLING')),
    ADD COLUMN shipment  text,
    ADD COLUMN service   text,
    ADD COLUMN link      text,
    ADD COLUMN label     bytea,
    ADD COLUMN heard     text,
    ADD COLUMN heard_at  timestamptz,
    ADD COLUMN problem   boolean NOT NULL DEFAULT false,
    ADD COLUMN booked_by uuid,
    ADD CHECK ((booked IS NULL) = (shipment IS NULL));
CREATE UNIQUE INDEX ON delivery.consignment (company_id, shipment);
