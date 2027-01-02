-- A version request must still fit the ordinary request limit. Only publication
-- makes these rows visible to catalog, saved query and workspace operations.
CREATE TABLE project_import (
    owner varchar(255) NOT NULL,
    workspace varchar(36) NOT NULL CHECK (workspace <> ''),
    position integer NOT NULL CHECK (position >= 0),
    payload jsonb NOT NULL,
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (owner, workspace, position),
    FOREIGN KEY (owner, workspace) REFERENCES query_library (owner, workspace) ON DELETE CASCADE
);
CREATE INDEX project_import_expiry ON project_import (expires_at);

-- Retain the original import receipt across restarts and subsequent edits.
ALTER TABLE query_library ADD COLUMN imported_project jsonb;
