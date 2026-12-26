-- A live chat is a ticket whose customer sits in front of a small window. This says whether they still do.
CREATE TABLE helpdesk.chat (
    company_id uuid        NOT NULL REFERENCES platform.company,
    ticket_id  uuid        NOT NULL,
    page       text,
    writing    boolean     NOT NULL DEFAULT false,
    seen_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, ticket_id),
    FOREIGN KEY (company_id, ticket_id) REFERENCES helpdesk.ticket (company_id, id)
);
-- Who takes chats right now.
CREATE TABLE helpdesk.chat_seat (
    company_id uuid        NOT NULL REFERENCES platform.company,
    user_id    uuid        NOT NULL REFERENCES platform.app_user,
    seen_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, user_id)
);
ALTER TABLE helpdesk.settings ADD COLUMN chat_open boolean NOT NULL DEFAULT false;
ALTER TABLE helpdesk.ticket DROP CONSTRAINT ticket_source_check;
ALTER TABLE helpdesk.ticket ADD CONSTRAINT ticket_source_check CHECK (source IN ('EMAIL', 'FORM', 'PORTAL', 'API', 'MANUAL', 'STAFF', 'CHAT'));
CALL platform.protect_company_table('helpdesk.chat');
CALL platform.protect_company_table('helpdesk.chat_seat');
