-- Work belongs to the permanent ID of an account, not to its user name, which can change or pass to someone else.
-- Work from earlier releases stays under the user name, where no account finds it, until an administrator links it:
--   SELECT name FROM former_owner WHERE account IS NULL;
--   SELECT link_former_owner('alice', 'the permanent ID of the account');
ALTER TABLE audit_event ADD COLUMN account varchar(255);

CREATE TABLE former_owner (
    name varchar(255) PRIMARY KEY,
    account varchar(255),
    linked_at timestamptz
);
CREATE INDEX former_owner_account ON former_owner (account);
INSERT INTO former_owner (name)
    SELECT owner FROM saved_query UNION SELECT owner FROM query_library UNION SELECT owner FROM workspace;

CREATE FUNCTION link_former_owner(former varchar, new_account varchar) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF coalesce(trim(new_account), '') = '' THEN
        RAISE EXCEPTION 'Give the permanent ID of the account.';
    END IF;
    UPDATE former_owner SET account = new_account, linked_at = now() WHERE name = former AND account IS NULL;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'No work is waiting under the user name %.', former;
    END IF;
    IF new_account = former THEN
        RETURN;
    END IF;
    INSERT INTO query_library (owner, workspace, revision)
        SELECT new_account, workspace, revision FROM query_library WHERE owner = former
        ON CONFLICT (owner, workspace) DO UPDATE SET revision = greatest(query_library.revision, excluded.revision);
    UPDATE query_write SET owner = new_account WHERE owner = former;
    DELETE FROM query_library WHERE owner = former;
    UPDATE saved_query SET owner = new_account WHERE owner = former;
    UPDATE workspace SET owner = new_account WHERE owner = former;
    UPDATE query_editor SET owner = new_account WHERE owner = former;
END $$;
