-- The last day for which the lists of the store know which prices begin and end. The first look on a new day brings them up to date.
ALTER TABLE website.site ADD COLUMN prices_on date;
