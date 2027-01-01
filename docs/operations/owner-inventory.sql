-- Read only. Run in the application schema on a restricted V7 or later restore.
-- Owner IDs are sensitive. Keep the output with the database administrator.
WITH owners AS (
    SELECT owner FROM saved_query
    UNION SELECT owner FROM query_library
), histories AS (
    SELECT q.owner, q.id, q.workspace, q.latest_version,
           count(v.id) AS versions, min(v.version) AS first_version, max(v.version) AS last_version
    FROM saved_query q LEFT JOIN query_version v ON v.query_id = q.id
    GROUP BY q.id
), receipts AS (
    SELECT owner, count(*) AS writes FROM query_write GROUP BY owner
)
SELECT o.owner,
       count(h.id) AS queries,
       count(h.id) FILTER (WHERE h.workspace <> '') AS project_queries,
       coalesce(sum(h.versions), 0) AS versions,
       count(h.id) FILTER (WHERE h.versions = 0 OR h.first_version <> 1
          OR h.last_version <> h.latest_version OR h.versions <> h.latest_version) AS broken_histories,
       coalesce(r.writes, 0) AS receipts
FROM owners o
LEFT JOIN histories h USING (owner)
LEFT JOIN receipts r USING (owner)
GROUP BY o.owner, r.writes
ORDER BY o.owner;
