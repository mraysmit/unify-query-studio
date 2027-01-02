-- Application database maintenance. Commit each batch separately.
-- 2,160 hours keeps the cutoff independent of daylight saving time.
WITH expired AS (
    SELECT id FROM audit_event
    WHERE at < CURRENT_TIMESTAMP - INTERVAL '2160 hours'
    ORDER BY at, id
    LIMIT 10000
)
DELETE FROM audit_event a USING expired e WHERE a.id = e.id;
