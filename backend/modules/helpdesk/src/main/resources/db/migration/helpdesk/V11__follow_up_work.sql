-- Work outside the help desk that a ticket started. Tasks and deals are of other modules, which an app may not have, so there is no key to them here.
CREATE TABLE helpdesk.follow_up (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL REFERENCES platform.company,
    ticket_id   uuid        NOT NULL,
    type        text        NOT NULL CHECK (type IN ('projects.task', 'crm.deal')),
    record_id   uuid        NOT NULL,
    told        boolean     NOT NULL DEFAULT false,
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, type, record_id),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON helpdesk.follow_up (company_id, ticket_id);
CALL platform.protect_company_table('helpdesk.follow_up');
