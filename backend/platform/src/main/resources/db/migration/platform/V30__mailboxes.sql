-- Mailboxes that are read for new mail. The column "sealed" keeps them out of what-if copies, which must not read the same mail.
CREATE TABLE platform.mailbox (
    id              uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id      uuid        NOT NULL REFERENCES platform.company,
    receiver        text        NOT NULL,
    address         text        NOT NULL,
    host            text        NOT NULL,
    port            integer     NOT NULL CHECK (port BETWEEN 1 AND 65535),
    username        text        NOT NULL,
    sealed          bytea       NOT NULL,
    -- Where we are: IMAP numbers are only valid together with this number of the folder.
    uid_validity    bigint      NOT NULL,
    last_uid        bigint      NOT NULL,
    -- Each check starts the next one. A higher number ends the ones that were planned before.
    turn            integer     NOT NULL DEFAULT 0,
    failures        integer     NOT NULL DEFAULT 0,
    error           text,
    checked_at      timestamptz,
    next_at         timestamptz,
    created_by      uuid,
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, id),
    UNIQUE (company_id, receiver)
);
CALL platform.protect_company_table('platform.mailbox');
CREATE TABLE platform.mailbox_mail (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid        NOT NULL,
    mailbox_id  uuid        NOT NULL,
    uid         bigint      NOT NULL,
    sender      text,
    subject     text,
    tries       integer     NOT NULL DEFAULT 1,
    outcome     text,
    at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (company_id, mailbox_id, uid),
    FOREIGN KEY (company_id, mailbox_id) REFERENCES platform.mailbox (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('platform.mailbox_mail');
