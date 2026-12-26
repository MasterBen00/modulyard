-- What the company knows, as pages in a tree. A page can be about a record of any module, such as a project.
CREATE TABLE documents.page (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL CHECK (btrim(name) <> ''),
    parent_id    uuid,
    text         text    NOT NULL DEFAULT '',
    rank         integer NOT NULL DEFAULT 0,
    -- Someone looks at it again on this day, so old advice does not stay for years.
    check_months integer CHECK (check_months BETWEEN 1 AND 60),
    check_on     date,
    about_type   text,
    about_id     uuid,
    UNIQUE (company_id, id),
    CHECK ((about_type IS NULL) = (about_id IS NULL)),
    FOREIGN KEY (company_id, parent_id) REFERENCES documents.page (company_id, id)
);
CALL platform.make_record_table('documents.page');
CALL platform.protect_company_table('documents.page');
CREATE INDEX ON documents.page (company_id, parent_id);
CREATE INDEX ON documents.page (company_id, about_id) WHERE about_id IS NOT NULL;
CREATE INDEX ON documents.page (company_id, check_on) WHERE check_on IS NOT NULL;
CREATE INDEX ON documents.page USING gin (name platform.gin_trgm_ops);
CREATE INDEX ON documents.page USING gin (text platform.gin_trgm_ops);
