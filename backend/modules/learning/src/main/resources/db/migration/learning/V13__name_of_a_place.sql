-- The buyer of places sees the name they typed, and not the name we know for that email address.
ALTER TABLE learning.seat ADD COLUMN name text;
