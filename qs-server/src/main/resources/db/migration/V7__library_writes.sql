-- Existing libraries start at revision zero. The first mutation creates a scope lock.
CREATE TABLE query_library (
    owner varchar(255) NOT NULL,
    workspace varchar(36) NOT NULL,
    revision bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (owner, workspace)
);

CREATE TABLE query_write (
    owner varchar(255) NOT NULL,
    workspace varchar(36) NOT NULL,
    write_id uuid NOT NULL,
    signature varchar(64) NOT NULL,
    logical_id uuid NOT NULL,
    version integer NOT NULL,
    PRIMARY KEY (owner, workspace, write_id),
    FOREIGN KEY (owner, workspace) REFERENCES query_library (owner, workspace) ON DELETE CASCADE
);
