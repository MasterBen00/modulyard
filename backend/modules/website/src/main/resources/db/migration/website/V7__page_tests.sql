-- Half of the visitors see version B of a page. What counts is how many of each half reach the goal.
CREATE TABLE website.page_test (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid        NOT NULL REFERENCES platform.company,
    page_id    uuid        NOT NULL,
    other      jsonb       NOT NULL,
    goal       text        NOT NULL CHECK (goal IN ('ORDER', 'MESSAGE', 'PAGE')),
    goal_path  text,
    state      text        NOT NULL DEFAULT 'RUNNING' CHECK (state IN ('RUNNING', 'ENDED')),
    used       text        CHECK (used IN ('A', 'B')),
    seen_a     integer     NOT NULL DEFAULT 0,
    seen_b     integer     NOT NULL DEFAULT 0,
    done_a     integer     NOT NULL DEFAULT 0,
    done_b     integer     NOT NULL DEFAULT 0,
    started_at timestamptz NOT NULL DEFAULT now(),
    ended_at   timestamptz,
    CHECK ((goal = 'PAGE') = (goal_path IS NOT NULL)),
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, page_id) REFERENCES website.page (company_id, id)
);
CREATE UNIQUE INDEX page_test_running ON website.page_test (company_id, page_id) WHERE state = 'RUNNING';
CALL platform.protect_company_table('website.page_test');
-- Only for the day itself, as the word of a visitor changes every day.
CREATE TABLE website.page_test_visitor (
    company_id uuid    NOT NULL REFERENCES platform.company,
    test_id    uuid    NOT NULL,
    day        date    NOT NULL,
    word       bytea   NOT NULL,
    version    text    NOT NULL CHECK (version IN ('A', 'B')),
    done       boolean NOT NULL DEFAULT false,
    PRIMARY KEY (company_id, test_id, word),
    FOREIGN KEY (company_id, test_id) REFERENCES website.page_test (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('website.page_test_visitor');
