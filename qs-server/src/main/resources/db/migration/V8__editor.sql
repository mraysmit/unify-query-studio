-- Separate the active draft from saved query history and from portable project identities.
CREATE TABLE query_editor (
    id uuid PRIMARY KEY,
    owner varchar(255) NOT NULL,
    workspace varchar(36) NOT NULL,
    revision bigint NOT NULL,
    state jsonb NOT NULL,
    expires_at timestamptz NOT NULL DEFAULT now() + interval '24 hours'
);
CREATE INDEX query_editor_expiry ON query_editor(expires_at);
CREATE INDEX query_editor_scope ON query_editor(owner, workspace);
CREATE TABLE editor_command (
    editor uuid NOT NULL REFERENCES query_editor(id) ON DELETE CASCADE,
    command_id uuid NOT NULL,
    signature varchar(64) NOT NULL,
    revision bigint NOT NULL,
    PRIMARY KEY (editor, command_id)
);
