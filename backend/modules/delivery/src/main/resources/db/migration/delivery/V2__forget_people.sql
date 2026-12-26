-- What a driver did stays, but who received it can be emptied when that person asks to be forgotten.
GRANT UPDATE (note, received_by, lat, lng) ON delivery.attempt TO modulyard_app;
GRANT DELETE ON delivery.proof TO modulyard_app;
