-- What a plan or add-on gives. An app asks for this before it lets a customer do something.
CREATE TABLE subscriptions.plan_feature (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    name       text    NOT NULL CHECK (name ~ '^[a-z0-9][a-z0-9_.-]{0,59}$'),
    -- Empty for no limit. For something that is counted as usage, this is the most in one period.
    most       numeric CHECK (most >= 0),
    UNIQUE (company_id, parent_id, name),
    FOREIGN KEY (company_id, parent_id) REFERENCES subscriptions.plan (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('subscriptions.plan_feature');
