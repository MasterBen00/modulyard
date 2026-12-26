-- Posts for social networks. People post by hand; this keeps the plan, the words and the yes of a colleague.
CREATE TABLE marketing.post (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid NOT NULL REFERENCES platform.company,
    name         text NOT NULL CHECK (btrim(name) <> ''),
    text         text NOT NULL CHECK (btrim(text) <> ''),
    post_on      date,
    post_time    text CHECK (post_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    campaign_id  uuid,
    state        text NOT NULL CHECK (state IN ('DRAFT', 'WAITING', 'APPROVED', 'POSTED')),
    asked_by_id  uuid REFERENCES platform.app_user,
    approved_by_id uuid REFERENCES platform.app_user,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, campaign_id) REFERENCES marketing.campaign (company_id, id)
);
CREATE TABLE marketing.post_place (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    network    text    NOT NULL CHECK (network IN ('FACEBOOK', 'INSTAGRAM', 'LINKEDIN', 'X', 'TIKTOK', 'YOUTUBE', 'WHATSAPP', 'OTHER')),
    text       text,
    address    text CHECK (address ~ '^https?://'),
    FOREIGN KEY (company_id, parent_id) REFERENCES marketing.post (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON marketing.post_place (company_id, parent_id);
CALL platform.make_record_table('marketing.post');
CALL platform.protect_company_table('marketing.post');
CALL platform.protect_company_table('marketing.post_place');
