-- How often a shared file can be downloaded (0 for only looking, empty for no limit), and whether each page says who it is for.
ALTER TABLE documents.shared_link ADD COLUMN most_downloads integer CHECK (most_downloads BETWEEN 0 AND 1000);
ALTER TABLE documents.shared_link ADD COLUMN marked boolean NOT NULL DEFAULT false;
