-- An invoice that the customer may pay in parts. The open item stays one; its day to pay is the day of the next part.
CREATE TABLE accounting.payment_plan (
    id           uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id   uuid    NOT NULL REFERENCES platform.company,
    name         text    NOT NULL,
    invoice_id   uuid    NOT NULL,
    contact_id   uuid    NOT NULL,
    state        text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'RUNNING', 'DONE', 'ENDED')),
    parts        integer CHECK (parts BETWEEN 2 AND 120),
    every        text    NOT NULL DEFAULT 'MONTH' CHECK (every IN ('WEEK', 'TWO_WEEKS', 'MONTH')),
    first_on     date,
    amount       numeric NOT NULL CHECK (amount > 0), -- what was open when it started
    rest         numeric NOT NULL,
    next_on      date,
    open_item_id uuid,
    due_before   date, -- the day to pay without the plan
    note         text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, invoice_id) REFERENCES accounting.invoice (company_id, id),
    FOREIGN KEY (company_id, contact_id) REFERENCES contacts.contact (company_id, id),
    FOREIGN KEY (company_id, open_item_id) REFERENCES accounting.open_item (company_id, id)
);
CREATE TABLE accounting.payment_plan_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    date       date    NOT NULL,
    amount     numeric NOT NULL CHECK (amount > 0),
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.payment_plan (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON accounting.payment_plan_line (company_id, parent_id);
CREATE INDEX ON accounting.payment_plan (company_id, invoice_id);
CREATE UNIQUE INDEX one_plan_for_a_debt ON accounting.payment_plan (company_id, open_item_id) WHERE state = 'RUNNING';

-- What is still to come of each part, with the day before or after which it is late. A debt without a plan has one part.
CREATE FUNCTION accounting.parts_of(item accounting.open_item) RETURNS TABLE (due_on date, amount numeric) LANGUAGE sql STABLE AS $$
    SELECT x.date, least(x.amount, x.upto - (p.amount - item.balance))
      FROM accounting.payment_plan p JOIN LATERAL (SELECT l.date, l.amount, sum(l.amount) OVER (ORDER BY l.date, l.position) AS upto FROM accounting.payment_plan_line l WHERE l.parent_id = p.id) x ON x.upto > p.amount - item.balance
     WHERE p.open_item_id = item.id AND p.state = 'RUNNING'
    UNION ALL
    SELECT item.due_on, item.balance WHERE item.balance > 0 AND NOT EXISTS (SELECT 1 FROM accounting.payment_plan p WHERE p.open_item_id = item.id AND p.state = 'RUNNING')
$$;

-- Whoever changes what is open, such as a receipt, a cheque or a credit note, moves the plan along.
CREATE FUNCTION accounting.follow_plan() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    plan accounting.payment_plan;
    next date;
BEGIN
    SELECT * INTO plan FROM accounting.payment_plan p WHERE p.open_item_id = NEW.id AND p.state IN ('RUNNING', 'DONE') ORDER BY p.id DESC LIMIT 1;
    IF NOT FOUND THEN RETURN NEW; END IF;
    SELECT min(x.date) INTO next FROM (SELECT l.date, sum(l.amount) OVER (ORDER BY l.date, l.position) AS upto FROM accounting.payment_plan_line l WHERE l.parent_id = plan.id) x WHERE x.upto > plan.amount - NEW.balance;
    UPDATE accounting.payment_plan p SET rest = NEW.balance, next_on = next, state = CASE WHEN NEW.balance = 0 THEN 'DONE' ELSE 'RUNNING' END WHERE p.id = plan.id;
    IF next IS NOT NULL AND next <> NEW.due_on THEN
        NEW.due_on := next;
        -- The next part gets reminders of its own.
        DELETE FROM accounting.reminder r WHERE r.open_item_id = NEW.id;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER follow_plan BEFORE UPDATE OF balance ON accounting.open_item FOR EACH ROW EXECUTE FUNCTION accounting.follow_plan();

-- What probably never comes in, booked before it is certain.
CREATE TABLE accounting.debt_reserve (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid    NOT NULL REFERENCES platform.company,
    name        text    NOT NULL,
    date        date    NOT NULL,
    state       text    NOT NULL DEFAULT 'DRAFT' CHECK (state IN ('DRAFT', 'POSTED', 'CANCELLED')),
    not_due     numeric NOT NULL DEFAULT 0 CHECK (not_due BETWEEN 0 AND 100),
    late30     numeric NOT NULL DEFAULT 0 CHECK (late30 BETWEEN 0 AND 100),
    late60     numeric NOT NULL DEFAULT 0 CHECK (late60 BETWEEN 0 AND 100),
    late90     numeric NOT NULL DEFAULT 0 CHECK (late90 BETWEEN 0 AND 100),
    late_more   numeric NOT NULL DEFAULT 0 CHECK (late_more BETWEEN 0 AND 100),
    total       numeric NOT NULL DEFAULT 0,
    before      numeric NOT NULL DEFAULT 0,
    change      numeric NOT NULL DEFAULT 0,
    entry_id    uuid,
    note        text,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, entry_id) REFERENCES accounting.entry (company_id, id)
);
CREATE TABLE accounting.debt_reserve_line (
    id         uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id uuid    NOT NULL REFERENCES platform.company,
    parent_id  uuid    NOT NULL,
    position   integer NOT NULL,
    age        text    NOT NULL,
    owed       numeric NOT NULL,
    percent    numeric NOT NULL,
    amount     numeric NOT NULL,
    FOREIGN KEY (company_id, parent_id) REFERENCES accounting.debt_reserve (company_id, id) ON DELETE CASCADE
);
CREATE INDEX ON accounting.debt_reserve_line (company_id, parent_id);
CALL platform.make_record_table('accounting.payment_plan');
CALL platform.make_record_table('accounting.debt_reserve');
CALL platform.protect_company_table('accounting.payment_plan');
CALL platform.protect_company_table('accounting.payment_plan_line');
CALL platform.protect_company_table('accounting.debt_reserve');
CALL platform.protect_company_table('accounting.debt_reserve_line');
