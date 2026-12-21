# Query Studio projects

## What gets saved

A `.qstudio` file is a versioned UTF-8 JSON document. [Northstar.qstudio](../../../samples/Northstar.qstudio) is a runnable example. Open it through **Open project** on a server with the configured `northstar` SQLite connection.

| Field | Meaning |
| --- | --- |
| `format`, `version` | `Query Studio` and integer `1` |
| `id`, `name` | Stable document UUID and the base name suggested for downloads |
| `activeConnection`, `connections` | The last database used and the list of database references |
| `settings` | Show Table Names, AutoJoin and Output All Fields for new queries |
| `queries` | Logical query ID, connection ID, name, description and versions in ascending order |
| `versions` | Version number, SQL, layout including parameter declarations, save time, author and catalog references for detecting schema changes |

The SQL for a query may refer to another query by UUID in the `queries` schema. Opening an independent copy preserves those logical IDs. Save As assigns a new document ID. Imported versions retain their timestamps and are attributed to the signed-in importer on the server. The file's author field carries no authority.

### Version 1 validation

The [project reader](../../../qs-ui/src/main/resources/META-INF/resources/js/projects/v1.js) checks the whole file before any restore request. A missing personal flag means a configured connection. Query descriptions and version authors are optional. A version needs an ISO timestamp with a time zone and an array of field references, which may be empty. Each reference carries the table as an array of identifier parts, the column and the type. Version numbers start at one and must be consecutive. Each normalized restore request must fit in 256 KiB of UTF-8 JSON.

The [layout](../../../qs-ui/src/main/resources/META-INF/resources/js/projects/layout.js) may be absent or null. Optional fields include source positions and paired sizes, column widths and properties, parameter type declarations, the saved view and whether headings should be read from data. Position coordinates must be finite and nonnegative. Sizes and widths must be positive. Null entries preserve column positions. Unknown fields are discarded when reading and exporting. SQL text and descriptions are preserved verbatim, so keep secrets out of those fields.

**Save query** adds a version to the open workspace. An asterisk beside the project name means that the workspace has changes pending. **Save project** saves an edited query first, asks for a query name if necessary and downloads a new snapshot. The browser handles the location and duplicate filenames. Confirm that the download completed before discarding work. The page cannot verify that a download reached disk.

**Recent projects** stores up to ten snapshots per account in the browser's IndexedDB database `qs.projects`. Both designers share the list on the same origin. The list can be cleared independently of downloads and database history. Browser storage may be cleared or disabled. When a download has no recent copy, closing or replacing the project prompts you to confirm the download or discard the project. Treat the project as sensitive because SQL literals, saved history and connection metadata can contain private information.

## Connection behavior

* Configured databases use server-defined IDs and the account's current permissions. JDBC URLs and server credentials stay on the server.
* A personal SQLite reference contains its display name and a stable, account-specific ID derived from the uploaded bytes. Keep the original file. If the server no longer has the upload, choose the same file when prompted. A different file, including a modified copy, has a different identity.
* Personal PostgreSQL definitions include the host, port, database and username. Reconnecting requires an explicit submission and the server's existing allowlist checks. Passwords and entered parameter values are excluded from serialization.
* Opening a project resolves each connection before installing its queries. All referenced targets must be available to the same account. Opening a document never runs its saved SQL automatically.

## Server storage and recovery

Migration V6 keeps existing library queries in the empty workspace. Each open document uses a fresh UUID sent in `X-Query-Studio-Project`. The authenticated principal and workspace together scope query lists, version reads, writes, deletes, saved-query sources and runs. A physical query row ID keeps version rows separate between copies. The project file contains no workspace token.

Migration V7 adds scoped write receipts and library revisions. An interrupted query save can be reconciled with its original write ID. Project export compares revisions before and after collecting histories. If a concurrent write changes the revision, the export fails and the current workspace stays open. Neither the write ID nor the revision belongs in the portable file.

On open, the browser posts each version to `/api/queries/restore` in a new workspace. Version insertion checks ownership, target access and ordering. Importing a historical version does not require its original schema to still exist. Normal compilation and run permissions apply on use. Reattached targets are staged together until the new library and active catalog are ready. A failed import aborts the registration and requests deletion of the candidate workspace. The existing design stays open. The normal 256 KiB request limit applies to each restored version.

Closing or replacing a project sends `DELETE /api/queries/project` for its working copy, including all versions. Cleanup when leaving a page is best effort. A crash or network failure can leave unreachable working rows on the server. Production deployments need retention and cleanup for abandoned workspaces. The browser file is the recovery copy after a server reset. Edits since the last project save can be lost.
