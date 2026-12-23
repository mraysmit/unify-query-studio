-- A workspace is one database in one library, holding any number of open queries (query_editor rows).
-- Opening, closing and switching change the workspace's revision. Each editor keeps its own.
CREATE TABLE workspace (
    id uuid PRIMARY KEY,
    owner varchar(255) NOT NULL,
    project varchar(36) NOT NULL,
    connection_id varchar(255) NOT NULL,
    revision bigint NOT NULL,
    expires_at timestamptz NOT NULL
);
CREATE INDEX workspace_expiry ON workspace(expires_at);
CREATE INDEX workspace_scope ON workspace(owner, project);

-- What each open or close command did, so that a repeated delivery gets the same answer.
CREATE TABLE workspace_command (
    workspace uuid NOT NULL REFERENCES workspace(id) ON DELETE CASCADE,
    command_id uuid NOT NULL,
    signature varchar(64) NOT NULL,
    editor uuid,
    PRIMARY KEY (workspace, command_id)
);

ALTER TABLE query_editor ADD COLUMN workspace_id uuid REFERENCES workspace(id) ON DELETE CASCADE;
ALTER TABLE query_editor ADD COLUMN position integer NOT NULL DEFAULT 0;
ALTER TABLE query_editor ADD COLUMN query_id uuid;
-- The version of the JSON in state. Format 1 is what V8 stored.
ALTER TABLE query_editor ADD COLUMN format integer NOT NULL DEFAULT 1;

-- Each unexpired editor gets a workspace of its own with the same ID, which an open page still has.
DELETE FROM query_editor WHERE expires_at <= now();
INSERT INTO workspace (id, owner, project, connection_id, revision, expires_at)
    SELECT id, owner, workspace, state ->> 'connectionId', 0, expires_at FROM query_editor;
-- The workspace now decides expiry. owner, workspace and expires_at stay on query_editor so that the
-- previous release can still read these rows after a rollback. Drop them in a later migration.
UPDATE query_editor SET workspace_id = id, query_id = (state ->> 'queryId')::uuid, expires_at = 'infinity';

CREATE INDEX query_editor_order ON query_editor(workspace_id, position);
CREATE UNIQUE INDEX query_editor_query ON query_editor(workspace_id, query_id);
