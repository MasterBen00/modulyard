-- Worked out every morning: which items the same customers take home together.
CREATE TABLE catalogue.bought_together (
    company_id uuid    NOT NULL REFERENCES platform.company,
    item_id    uuid    NOT NULL,
    other_id   uuid    NOT NULL,
    times      integer NOT NULL,
    of_times   integer NOT NULL,
    place      integer NOT NULL,
    PRIMARY KEY (company_id, item_id, other_id),
    FOREIGN KEY (company_id, item_id) REFERENCES catalogue.item (company_id, id),
    FOREIGN KEY (company_id, other_id) REFERENCES catalogue.item (company_id, id)
);
CALL platform.protect_company_table('catalogue.bought_together');
