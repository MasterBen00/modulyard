-- A rule asks one person, or anyone with a role. Steps go one after the other; the same step is asked together.
ALTER TABLE platform.approval_rule
    ALTER COLUMN approver_id DROP NOT NULL,
    ADD COLUMN role_id uuid,
    ADD COLUMN step    integer NOT NULL DEFAULT 1 CHECK (step BETWEEN 1 AND 9),
    -- After this many days somebody else may decide too
    ADD COLUMN days    integer CHECK (days BETWEEN 1 AND 90),
    ADD COLUMN late_approver_id uuid REFERENCES platform.app_user,
    ADD CHECK (num_nonnulls(approver_id, role_id) = 1),
    ADD FOREIGN KEY (company_id, role_id) REFERENCES platform.role (company_id, id);

ALTER TABLE platform.approval
    ALTER COLUMN approver_id DROP NOT NULL,
    ADD COLUMN role_id uuid,
    ADD COLUMN step    integer NOT NULL DEFAULT 1,
    ADD COLUMN days    integer,
    ADD COLUMN late_approver_id uuid REFERENCES platform.app_user,
    ADD COLUMN late_at timestamptz,
    ADD CHECK (num_nonnulls(approver_id, role_id) = 1),
    ADD FOREIGN KEY (company_id, role_id) REFERENCES platform.role (company_id, id),
    DROP CONSTRAINT approval_state_check,
    ADD CONSTRAINT approval_state_check CHECK (state IN ('LATER', 'WAITING', 'APPROVED', 'REFUSED', 'DROPPED'));

-- Who decides for somebody who is away.
CREATE TABLE platform.stand_in (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid NOT NULL REFERENCES platform.company,
    user_id     uuid NOT NULL REFERENCES platform.app_user,
    stand_in_id uuid NOT NULL REFERENCES platform.app_user,
    starts_on   date NOT NULL,
    ends_on     date NOT NULL,
    UNIQUE (company_id, user_id),
    CHECK (ends_on >= starts_on),
    CHECK (stand_in_id <> user_id)
);
CALL platform.protect_company_table('platform.stand_in');

/* Whether this person was asked: by name, through a role, as a stand-in, or because it took too long. */
CREATE FUNCTION platform.asks(a platform.approval, person uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT EXISTS (SELECT 1 FROM platform.membership m WHERE m.company_id = a.company_id AND m.user_id = person AND m.active)
       AND (a.approver_id = person
            OR (a.late_at IS NOT NULL AND a.late_approver_id = person)
            OR EXISTS (SELECT 1 FROM platform.membership_role r JOIN platform.membership m ON m.company_id = r.company_id AND m.id = r.membership_id
                        WHERE r.company_id = a.company_id AND r.role_id = a.role_id AND m.user_id = person)
            OR EXISTS (SELECT 1 FROM platform.stand_in s JOIN platform.company c ON c.id = s.company_id
                        WHERE s.company_id = a.company_id AND s.user_id = a.approver_id AND s.stand_in_id = person
                          AND (now() AT TIME ZONE c.time_zone)::date BETWEEN s.starts_on AND s.ends_on))
$$;
