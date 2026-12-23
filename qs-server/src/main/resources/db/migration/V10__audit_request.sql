-- The request that caused the event: the X-Request-ID the user was given, and the ID in the server's log.
ALTER TABLE audit_event ADD COLUMN request_id uuid;
