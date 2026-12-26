-- Several courses one after the other, such as the first month in the shop.
CREATE TABLE learning.path (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    about      text,
    UNIQUE (company_id, id)
);
CALL platform.make_record_table('learning.path');
CALL platform.protect_company_table('learning.path');
CREATE TABLE learning.path_course (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    course_id  uuid    NOT NULL,
    UNIQUE (company_id, parent_id, course_id),
    FOREIGN KEY (company_id, parent_id) REFERENCES learning.path (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
CALL platform.protect_company_table('learning.path_course');
ALTER TABLE learning.rule ALTER COLUMN course_id DROP NOT NULL;
ALTER TABLE learning.rule ADD COLUMN path_id uuid;
ALTER TABLE learning.rule ADD CONSTRAINT rule_path FOREIGN KEY (company_id, path_id) REFERENCES learning.path (company_id, id);
ALTER TABLE learning.rule ADD CONSTRAINT course_or_path CHECK ((course_id IS NULL) <> (path_id IS NULL));
