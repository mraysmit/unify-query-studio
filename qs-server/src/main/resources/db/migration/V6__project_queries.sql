-- A file can be opened twice. Its SQL refers to logical IDs, while version rows
-- still belong to a unique physical query. An empty workspace is the existing library.
ALTER TABLE saved_query ADD COLUMN workspace varchar(36) NOT NULL DEFAULT '';
ALTER TABLE saved_query ADD COLUMN logical_id uuid;
UPDATE saved_query SET logical_id = id;
ALTER TABLE saved_query ALTER COLUMN logical_id SET NOT NULL;
CREATE UNIQUE INDEX saved_query_workspace ON saved_query (owner, workspace, logical_id);
