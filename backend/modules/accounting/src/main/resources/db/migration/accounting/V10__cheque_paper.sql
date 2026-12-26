-- Where the words go on the cheques of one bank account, in millimetres from the top left corner.
CREATE TABLE accounting.cheque_paper (
    id          uuid PRIMARY KEY DEFAULT uuidv7(),
    company_id  uuid         NOT NULL REFERENCES platform.company,
    name        text         NOT NULL CHECK (btrim(name) <> ''),
    bank_id     uuid         NOT NULL,
    width       numeric(5,1) NOT NULL CHECK (width BETWEEN 100 AND 300),
    height      numeric(5,1) NOT NULL CHECK (height BETWEEN 50 AND 300),
    date_x      numeric(5,1) NOT NULL, date_y numeric(5,1) NOT NULL,
    date_step   numeric(4,1) NOT NULL CHECK (date_step BETWEEN 0 AND 20),
    payee_x     numeric(5,1) NOT NULL, payee_y numeric(5,1) NOT NULL,
    words_x     numeric(5,1) NOT NULL, words_y numeric(5,1) NOT NULL,
    words_width numeric(5,1) NOT NULL CHECK (words_width BETWEEN 20 AND 300),
    words_step  numeric(4,1) NOT NULL CHECK (words_step BETWEEN 3 AND 20),
    amount_x    numeric(5,1) NOT NULL, amount_y numeric(5,1) NOT NULL,
    size        numeric(4,1) NOT NULL CHECK (size BETWEEN 6 AND 20),
    crossed     boolean      NOT NULL,
    UNIQUE (company_id, id),
    FOREIGN KEY (company_id, bank_id) REFERENCES accounting.account (company_id, id)
);
CALL platform.make_record_table('accounting.cheque_paper');
CREATE UNIQUE INDEX cheque_paper_bank ON accounting.cheque_paper (company_id, bank_id) WHERE archived_at IS NULL;
CALL platform.protect_company_table('accounting.cheque_paper');
