# Query Studio user guide

**Version 1.0 · Current designer · Updated 21 December 2026**

Start here to build a read-only preview and save a portable project. The Access and Unify pages share the same query behavior. Use the [setup and test commands](../README.md#building-and-testing) when preparing a new checkout.

**Contents**

- [Prerequisites](#prerequisites) · [Running the designer locally](#running-the-designer-locally) · [First saved query](#first-saved-query) · [Working with .qstudio projects](#working-with-qstudio-projects)
- [What gets saved](#what-gets-saved) · [Connection behavior](#connection-behavior) · [Server storage and recovery](#server-storage-and-recovery) · [Troubleshooting](#troubleshooting)

## Prerequisites

- **JDK 25**
- **Maven 3.9+**
- **Docker**, running. Server integration tests use PostgreSQL containers. In `qs-api`, Quarkus Dev Services starts the application's PostgreSQL database and a Keycloak, and Testcontainers starts the PostgreSQL target database for the PostgreSQL tests.
- Maven installs Node.js 22.22.2 and npm 10.9.4 locally for `qs-ui`. Put Node.js 22.22.2 and npm on the `PATH` for manual npm commands and the browser coverage profile. Production serves the generated resources from Quarkus.

## Running the designer locally

1. From the project root, generate the SQLite files in **`samples/`**. This creates missing files and keeps existing ones. The folder survives `mvn clean`.

   ```sh
   mvn -pl qs-testkit compile org.codehaus.mojo:exec-maven-plugin:3.6.2:java "-Dexec.mainClass=com.unify.querystudio.testkit.NorthstarDatabase"
   ```

   In **Open database → SQLite file**, browse to `samples/northstar.db` or `samples/northstar-secondary.db`. The two files contain the same rows, with different SQLite metadata so each opens as a separate database. Files you upload this way appear in **Recent files**. To run the guided demo, use the configured connections below.

2. Build the server and UI dependencies, then start the API in dev mode with both connections. Repeat the install after changing either dependency.

   ```sh
   mvn -pl qs-server,qs-ui -am install -DskipTests
   mvn -pl qs-api quarkus:dev -Ddebug=false -Dquarkus.console.enabled=false \
     "-Dqs.connections.northstar.name=Northstar sample" \
     -Dqs.connections.northstar.dialect=sqlite \
     "-Dqs.connections.northstar.jdbc-url=jdbc:sqlite:$PWD/samples/northstar.db" \
     -Dqs.connections.northstar.use-roles=user \
     -Dqs.connections.northstar.run-roles=user \
     "-Dqs.connections.northstar-secondary.name=Northstar archive" \
     -Dqs.connections.northstar-secondary.dialect=sqlite \
     "-Dqs.connections.northstar-secondary.jdbc-url=jdbc:sqlite:$PWD/samples/northstar-secondary.db" \
     -Dqs.connections.northstar-secondary.use-roles=user \
     -Dqs.connections.northstar-secondary.run-roles=user
   ```

3. Open <http://localhost:8080>.

In dev mode every request is signed in as the user `dev` with the role `user`, so no login page appears. To use the real sign-in through the Dev Services Keycloak, set `-Dqs.dev.sign-in.enabled=false`. Its users are `alice`/`alice` and `bob`/`bob`. The Dev Services database is temporary. Save a .qstudio project before stopping dev mode to keep your work.

### Opening your own database

Choose **File › New query** and select **Design view** to choose tables or **SQL view** to write SQL in the current database. **File › Save query** asks for a name the first time and saves a new version on later saves. If the query is empty, Save offers **Add tables** and **Write SQL**. Open a saved query from **File › Open › Queries**.

**Query info** shows the save status and version history. **Close database** returns to the start screen. **Options** sets defaults for new queries.

Select **Open database** on the start card or choose **File › Open › Open database**. Clicking the database name in the title bar also opens that list. You can add a connection even if there are no sample databases.

**Recent files** on the start card and in **File › Open** lists up to ten files and databases you opened successfully in this browser, newest first. Select one to reopen it. **Clear list** removes the history for your account in this browser and keeps your connections and saved queries. Demo databases stay out of the list. Personal files remain available while their server-side copies exist.

- **SQLite file** opens a read-only copy of a file you browse to on your computer. Use a closed database or a consistent backup up to 64 MiB. A separate WAL file is not included.
- **PostgreSQL** connects directly from the Query Studio server. Enter the host, port, database, username and password of a read-only account, then give the connection a display name. Local development accepts `localhost` and `127.0.0.1`, including Docker ports. Remote endpoints require an administrator to allow the host and port and a certificate trusted by the server.

**Connect and open** checks the catalog and prompts about unsaved work before changing the active design. Each account can keep eight personal connections. They survive a page reload and expire on server restart. Select **Forget** on an inactive personal connection to release it earlier. Reconnecting the same PostgreSQL target and username or the identical SQLite file restores access to its saved queries. A changed SQLite file is a separate snapshot.

For deployments, serve the application over HTTPS, grant `qs.personal.roles` only to trusted users and restrict outbound database access. The default development identity is shared by everyone who can reach the dev server. Keep it bound to loopback.

### Running the automated demo

Choose **Open database** on the start screen or in **File › Open**. Expand **Database**, choose a Northstar sample under **Demo databases**, then select **Open**. The sample opens directly on the server without an upload or login details. Samples stay out of both shortcut lists.

Choose **Run demo** in the designer’s title bar. Select a walkthrough or run all 26. **Instant** is intended for testing.

Choose **Switch databases and keep your edits** to see **File › Open** and the title bar shortcut. The demo adds City to a saved customer query, cancels the first switch, then uses **Save & continue**. It shows the second sample’s blank design and cleared search, switches back and reopens the query to check that City was saved.

Reserve `northstar` and `northstar-secondary` for disposable Northstar samples. Either can use SQLite or PostgreSQL. If only `northstar` is available, the demo closes and reopens it to demonstrate the same save prompt. Other connections stay outside the tour.

The tour makes temporary server saves under the signed-in account. It removes only its own saved IDs on completion or Stop. Audit records remain. Check the results panel for any cleanup failure. The [coverage map](IMPLEMENTATION_PLAN.md#automated-demo-coverage) distinguishes the walkthroughs from behaviours verified separately in Chromium.

## First saved query

1. Select a configured sample connection and open a new query. Add a table from the catalogue to the design canvas.
2. Add a column to the grid, then set the sort order or criteria. Review the generated SQL before choosing **Run**. The result is a bounded, read-only preview.
3. Choose **Save query** to record a version. Choose **Save project** to download a portable copy. Retain that file before changing databases.
4. Reopen the saved project and verify the connection, columns, criteria and SQL. Reconnect any missing database before running the query again.

## Working with .qstudio projects

Choose **New project** on the start screen, give it a name and open a database. From the designer, **File → New project** starts an empty query list on the current database. To bring in the current database's existing library instead, choose **File → Save project** while working without a project.

* **Save query** records a version in the open workspace. **File → Save project** or **Ctrl+S** includes the edited query and downloads the project. Each download creates a file through the browser. **Save project as** gives the copy a new name and its own recent entry.
* **File → Open** opens another project or switches databases. Each project keeps the connections it has used, the active database, designer options and all its saved query versions. The navigation pane shows the current database's queries.
* **Close project** returns to the start screen. **Recent projects** holds the last ten opened or saved snapshots in this browser for this account. Clear the list to remove those browser copies. Opening from disk reads the selected file.
* To try the example with the locally configured Northstar database, open [samples/Northstar.qstudio](../samples/Northstar.qstudio), double-click **Seattle customers** and choose **Run**. Version 1 lists all cities.

Keep the downloaded file and any original SQLite databases. The project is readable JSON and can contain business data in SQL, descriptions and connection details. Database contents, connection passwords and entered parameter values stay outside it. Reconnecting requires the same account and SQLite file contents or the PostgreSQL sign-in. See [project storage](USER_GUIDE.md#what-gets-saved) for details.

## What gets saved

A `.qstudio` file is a versioned UTF-8 JSON document. [Northstar.qstudio](../samples/Northstar.qstudio) is a runnable example. Open it through **Open project** on a server with the configured `northstar` SQLite connection.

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

The [project reader](../qs-ui/src/main/resources/META-INF/resources/js/projects/v1.js) checks the whole file before any restore request. A missing personal flag means a configured connection. Query descriptions and version authors are optional. A version needs an ISO timestamp with a time zone and an array of field references, which may be empty. Each reference carries the table as an array of identifier parts, the column and the type. Version numbers start at one and must be consecutive. Each normalized restore request must fit in 256 KiB of UTF-8 JSON.

The [layout](../qs-ui/src/main/resources/META-INF/resources/js/projects/layout.js) may be absent or null. Optional fields include source positions and paired sizes, column widths and properties, parameter type declarations, the saved view and whether headings should be read from data. Position coordinates must be finite and nonnegative. Sizes and widths must be positive. Null entries preserve column positions. Unknown fields are discarded when reading and exporting. SQL text and descriptions are preserved verbatim, so keep secrets out of those fields.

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

## Troubleshooting

If the connection is unavailable, check the [server configuration](../README.md#configuration) and your grants. If schema drift prevents execution, compare the saved columns with the current catalogue before editing. When a save response is lost, check version history before submitting a second save. Keep an independent project download before recovery.
