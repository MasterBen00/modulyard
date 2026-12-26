-- What somebody can do after a course. The skill itself lives in another module, which may not be there, so nothing points to it here.
CREATE TABLE learning.course_skill (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    skill_id   uuid    NOT NULL,
    level      integer NOT NULL CHECK (level BETWEEN 1 AND 5),
    FOREIGN KEY (company_id, parent_id) REFERENCES learning.course (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('learning.course_skill');
CREATE INDEX ON learning.course_skill (company_id, parent_id);
