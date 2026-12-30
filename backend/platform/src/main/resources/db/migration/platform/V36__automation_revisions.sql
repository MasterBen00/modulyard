ALTER TABLE platform.automation ADD COLUMN revision integer NOT NULL DEFAULT 1 CHECK (revision > 0);
ALTER TABLE platform.automation_run ADD COLUMN revision integer NOT NULL DEFAULT 1 CHECK (revision > 0);

CREATE TABLE platform.automation_revision (
    company_id uuid NOT NULL,
    automation_id uuid NOT NULL,
    revision integer NOT NULL,
    config jsonb NOT NULL,
    saved_by uuid NOT NULL REFERENCES platform.app_user,
    saved_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (company_id, automation_id, revision),
    FOREIGN KEY (company_id, automation_id) REFERENCES platform.automation (company_id, id) ON DELETE CASCADE
);
CALL platform.protect_company_table('platform.automation_revision');

INSERT INTO platform.automation_revision (company_id, automation_id, revision, saved_by, config)
SELECT a.company_id, a.id, a.revision, a.works_as,
       jsonb_build_object('name', a.name, 'type', a.record_type, 'startsWhen', a.starts_when, 'conditions', a.conditions,
                          'action', a.action, 'settings', a.settings, 'once', a.once, 'active', a.active)
  FROM platform.automation a;

CREATE FUNCTION platform.save_automation_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.revision = NEW.revision THEN RETURN NEW; END IF;
    INSERT INTO platform.automation_revision (company_id, automation_id, revision, saved_by, config)
    VALUES (NEW.company_id, NEW.id, NEW.revision, NEW.works_as,
        jsonb_build_object('name', NEW.name, 'type', NEW.record_type, 'startsWhen', NEW.starts_when, 'conditions', NEW.conditions,
                           'action', NEW.action, 'settings', NEW.settings, 'once', NEW.once, 'active', NEW.active));
    IF TG_OP = 'UPDATE' THEN
        UPDATE platform.automation_run SET status = 'failed', result = 'Superseded by a new rule revision', finished_at = now()
         WHERE automation_id = NEW.id AND revision <> NEW.revision AND status = 'waiting';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER save_revision AFTER INSERT OR UPDATE ON platform.automation
    FOR EACH ROW EXECUTE FUNCTION platform.save_automation_revision();
