-- Every published state of a page, so an earlier one can come back. And a day on which changes go online by themselves.
ALTER TABLE website.page ADD COLUMN publish_on date;
CREATE TABLE website.page_version (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    page_id    uuid        NOT NULL,
    live       jsonb       NOT NULL,
    user_id    uuid REFERENCES platform.app_user,
    made_at    timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (company_id, page_id) REFERENCES website.page (company_id, id)
);
CALL platform.protect_company_table('website.page_version');
CREATE INDEX ON website.page_version (company_id, page_id);
INSERT INTO website.page_version (company_id, page_id, live, made_at) SELECT company_id, id, live, coalesce(published_at, now()) FROM website.page WHERE live IS NOT NULL;
