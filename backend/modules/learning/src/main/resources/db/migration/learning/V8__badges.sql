-- Points and badges for learners. Points are not kept: they follow from the courses somebody finished.
ALTER TABLE learning.settings ADD COLUMN points boolean NOT NULL DEFAULT false;
CREATE TABLE learning.badge (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    name       text NOT NULL CHECK (btrim(name) <> ''),
    about      text,
    needs      text NOT NULL CHECK (needs IN ('COURSES', 'POINTS', 'FULL', 'COURSE')),
    amount     integer CHECK (amount BETWEEN 1 AND 1000000),
    course_id  uuid,
    UNIQUE (company_id, id),
    CHECK ((needs = 'COURSE') = (course_id IS NOT NULL)),
    CHECK ((needs = 'COURSE') = (amount IS NULL)),
    FOREIGN KEY (company_id, course_id) REFERENCES learning.course (company_id, id)
);
CALL platform.make_record_table('learning.badge');
CALL platform.protect_company_table('learning.badge');
CREATE TABLE learning.badge_given (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    badge_id   uuid NOT NULL,
    user_id    uuid REFERENCES platform.app_user,
    contact_id uuid,
    given_on   date NOT NULL,
    CHECK ((user_id IS NULL) <> (contact_id IS NULL)),
    UNIQUE NULLS NOT DISTINCT (company_id, badge_id, user_id, contact_id),
    FOREIGN KEY (company_id, badge_id) REFERENCES learning.badge (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id)
);
CALL platform.protect_company_table('learning.badge_given');
