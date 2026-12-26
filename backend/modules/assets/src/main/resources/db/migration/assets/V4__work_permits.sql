-- Dangerous work, and what has to be in place before somebody starts it.
CREATE TABLE assets.permit (
    id            uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id    uuid        NOT NULL REFERENCES platform.company,
    name          text        NOT NULL CHECK (btrim(name) <> ''),
    kind          text        NOT NULL CHECK (kind IN ('HOT', 'HEIGHT', 'ELECTRIC', 'CONFINED', 'DIGGING', 'LIFTING', 'VISIT', 'OTHER')),
    state         text        NOT NULL DEFAULT 'ASKED' CHECK (state IN ('ASKED', 'APPROVED', 'REFUSED', 'CLOSED')),
    place         text        NOT NULL,
    asset_id      uuid,
    work_order_id uuid,
    supplier_id   uuid,
    worker_id     uuid REFERENCES platform.app_user,
    people        text,
    starts_at     timestamptz NOT NULL,
    ends_at       timestamptz NOT NULL CHECK (ends_at > starts_at),
    dangers       text        NOT NULL,
    approved_by_id uuid REFERENCES platform.app_user,
    approved_at   timestamptz,
    closed_at     timestamptz,
    note          text,
    UNIQUE (company_id, id),
    CHECK ((state IN ('APPROVED', 'CLOSED')) = (approved_at IS NOT NULL)),
    FOREIGN KEY (company_id, asset_id) REFERENCES assets.asset (company_id, id),
    FOREIGN KEY (company_id, work_order_id) REFERENCES assets.work_order (company_id, id),
    FOREIGN KEY (company_id, supplier_id) REFERENCES contacts.contact (company_id, id)
);
CREATE TABLE assets.permit_step (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    step       text    NOT NULL,
    done       boolean NOT NULL DEFAULT false,
    FOREIGN KEY (company_id, parent_id) REFERENCES assets.permit (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON assets.permit_step (company_id, parent_id);
CALL platform.make_record_table('assets.permit');
CALL platform.protect_company_table('assets.permit');
CALL platform.protect_company_table('assets.permit_step');
CREATE INDEX ON assets.permit (company_id, work_order_id);
-- This work starts only while an approved permit holds.
ALTER TABLE assets.work_order ADD COLUMN needs_permit boolean NOT NULL DEFAULT false;
