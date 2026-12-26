-- The store as data, for a design or an app of the company's own. api_sites are the websites and apps that may use it.
ALTER TABLE website.site ADD COLUMN api boolean NOT NULL DEFAULT false, ADD COLUMN api_sites text[] NOT NULL DEFAULT '{}';
