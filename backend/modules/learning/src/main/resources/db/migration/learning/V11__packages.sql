-- Courses made with other tools, as SCORM or xAPI packages. The zip file stays whole, and this says where each file in it is.
CREATE TABLE learning.package (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid NOT NULL REFERENCES platform.company,
    file_id    uuid NOT NULL,
    name       text NOT NULL,
    standard   text NOT NULL CHECK (standard IN ('SCORM_12', 'SCORM_2004', 'XAPI')),
    items      jsonb NOT NULL,
    UNIQUE (company_id, id),
    UNIQUE (company_id, file_id),
    FOREIGN KEY (company_id, file_id) REFERENCES learning.file (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('learning.package');
CREATE TABLE learning.package_entry (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    package_id  uuid    NOT NULL,
    path        text    NOT NULL,
    starts      bigint  NOT NULL,
    packed      bigint  NOT NULL,
    size        bigint  NOT NULL,
    deflated    boolean NOT NULL,
    UNIQUE (company_id, package_id, path),
    FOREIGN KEY (company_id, package_id) REFERENCES learning.package (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('learning.package_entry');
-- What a package said about one learner.
CREATE TABLE learning.package_result (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid        NOT NULL REFERENCES platform.company,
    enrolment_id uuid        NOT NULL,
    lesson       uuid        NOT NULL,
    state        text        NOT NULL DEFAULT 'OPEN' CHECK (state IN ('OPEN', 'FAILED', 'DONE')),
    score        numeric CHECK (score BETWEEN 0 AND 100),
    seconds      integer     NOT NULL DEFAULT 0 CHECK (seconds >= 0),
    data         jsonb       NOT NULL DEFAULT '{}',
    updated_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, enrolment_id, lesson),
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);
CALL platform.protect_company_table('learning.package_result');
-- One time that somebody opened a package. Its address works for some hours, and only for that package and learner.
CREATE TABLE learning.play (
    id             uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id     uuid        NOT NULL REFERENCES platform.company,
    package_id     uuid        NOT NULL,
    enrolment_id   uuid        NOT NULL,
    lesson         uuid        NOT NULL,
    token_hash     bytea       NOT NULL UNIQUE,
    seconds_before integer     NOT NULL,
    ends_at        timestamptz NOT NULL,
    FOREIGN KEY (company_id, package_id) REFERENCES learning.package (company_id, id) ON DELETE CASCADE,
    FOREIGN KEY (company_id, enrolment_id) REFERENCES learning.enrolment (company_id, id)
);
CALL platform.protect_company_table('learning.play');
