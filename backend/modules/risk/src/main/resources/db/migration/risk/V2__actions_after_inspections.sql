-- What happens when something is not good. Without a person nothing is made.
-- A course belongs to the learning module, which may not be in the app, so there is no foreign key.
ALTER TABLE risk.checklist
    ADD COLUMN action_by_id uuid REFERENCES platform.app_user,
    ADD COLUMN action_days  integer NOT NULL DEFAULT 7 CHECK (action_days BETWEEN 0 AND 365),
    ADD COLUMN course_id    uuid;
ALTER TABLE risk.action
    ADD COLUMN proof_needed boolean NOT NULL DEFAULT false,
    ADD COLUMN course_id    uuid,
    ADD COLUMN enrolment_id uuid;
