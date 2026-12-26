-- What a job asks of a driver, what a driver can do, and the hours when traffic is slow.
ALTER TABLE delivery.driver ADD COLUMN skills text[];
ALTER TABLE delivery.job ADD COLUMN needs text[];
ALTER TABLE delivery.settings ADD COLUMN slow_times jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(slow_times) = 'array');
