-- Services that are held as a video call. The address of the meeting server comes from the company, and each booking gets a room of its own there.
ALTER TABLE bookings.settings ADD COLUMN meeting_url text;
ALTER TABLE bookings.service ADD COLUMN video boolean NOT NULL DEFAULT false;
ALTER TABLE bookings.booking ADD COLUMN meeting_link text;
ALTER TABLE bookings.session ADD COLUMN meeting_link text;
