-- Keep pre-upgrade messages for the existing retention policy. New events omit message.
ALTER TABLE audit_event
    ADD COLUMN sql_state varchar(5) CHECK (sql_state ~ '^[0-9A-Z]{5}$'),
    ADD COLUMN vendor_code integer;
