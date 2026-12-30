-- A whole class is reminded once a day at most, however often somebody presses the button.
ALTER TABLE school.notice ADD COLUMN reminded_on date;
