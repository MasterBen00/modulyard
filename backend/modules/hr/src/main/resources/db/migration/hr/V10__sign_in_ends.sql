-- Somebody who left keeps nothing open: their sign-in to this company ends after the last day.
ALTER TABLE hr.employee ADD COLUMN sign_in_ends boolean NOT NULL DEFAULT false;
