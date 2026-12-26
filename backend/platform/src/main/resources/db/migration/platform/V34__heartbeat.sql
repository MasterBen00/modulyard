-- The app writes the time here every few seconds when reports read from a copy of the database. What the copy shows tells how old it is.
CREATE TABLE platform.heartbeat (
    one boolean PRIMARY KEY DEFAULT true CHECK (one),
    at  timestamptz NOT NULL DEFAULT now()
);
INSERT INTO platform.heartbeat DEFAULT VALUES;
GRANT SELECT ON platform.heartbeat TO modulyard_app;
GRANT UPDATE (at) ON platform.heartbeat TO modulyard_app;
