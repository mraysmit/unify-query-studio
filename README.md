# Query Studio

Query Studio is a visual query designer in the style of Microsoft Access, running in the browser. Users drop tables onto a canvas, draw joins, and fill in a design grid. The server turns the design into SQL for the target database. Apache Calcite does that work: its parser, validator and SQL generator handle every query, and Query Studio has no query model of its own.

Query Studio is a designer, not a query tool. What it produces is a valid SQL string for the target database. When you run a query here, you get a read-only preview with limits on time and rows, so you can check the design.

![Designer screen layout](docs/images/ui-screen-layout.png)

## Designer modules

The [production plan](docs/IMPLEMENTATION_PLAN.md#implementation-order) tracks the transfer of browser workflows into Java. Maven builds four production JARs and one test-support JAR. The parent POM only coordinates the build. The [workflow inventory](docs/operations/workflows.md) maps each designer action to its current UI, HTTP requests, stored state, Java owner and tests. The [implementation record](docs/IMPLEMENTATION_RECORD.md) lists finished changes and their checks. The [earlier record](docs/archive/2026-12-21/modularisation-tasks.md) links the qualification evidence to the [original review](docs/archive/2026-12-21/modularisation-review.md).

## Features

- **Connections set up by an administrator.** Users choose a connection by name. They never see or type JDBC URLs. Groups are given access to each connection, for designing and for running queries separately.
- **Catalog.** Tables, views, columns, primary keys and foreign keys are read from the database. Each table's details are read only when a query uses it, so large schemas stay fast.
- **Canvas and grid, as in Access.** Joins are drawn from foreign keys and Access's AutoJoin rule. Join Properties offers inner, left and right joins. The grid has Field, Table, Total, Sort, Show, Criteria and any number of *or* rows, plus Unique Values, Top Values and parameter prompts. Cells hold standard SQL.
- **Two-way SQL view.** The SQL follows the design as you edit it. When you edit the SQL, the design is rebuilt if the designer can show that query. Otherwise the query stays SQL-only, as in Access.
- **Preview runs.** Typed results with limits on rows and time, and runs can be cancelled.
- **Saved queries.** Saved on the server with version history and optimistic locking. When a saved query opens, it reports any changes to the database it depends on (schema drift).
- **Audit log.** Records who ran what SQL, on which connection, when, and how many rows came back.
- **Supported databases:** SQLite and PostgreSQL. A new database is added as a Calcite `SqlDialect` plus type and binding rules, without changes to the core.

## Working with .qstudio projects

Choose **New project** on the start screen, give it a name and open a database. From the designer, **File → New project** starts an empty query list on the current database. To bring in the current database's existing library instead, choose **File → Save project** while working without a project.

* **Save query** records a version in the open workspace. **File → Save project** or **Ctrl+S** includes the edited query and downloads the project. Each download creates a file through the browser. **Save project as** gives the copy a new name and its own recent entry.
* **File → Open** opens another project or switches databases. Each project keeps the connections it has used, the active database, designer options and all its saved query versions. The navigation pane shows the current database's queries.
* **Close project** returns to the start screen. **Recent projects** holds the last ten opened or saved snapshots in this browser for this account. Clear the list to remove those browser copies. Opening from disk reads the selected file.
* To try the example with the locally configured Northstar database, open [samples/Northstar.qstudio](samples/Northstar.qstudio), double-click **Seattle customers** and choose **Run**. Version 1 lists all cities.

Keep the downloaded file and any original SQLite databases. The project is readable JSON and can contain business data in SQL, descriptions and connection details. Database contents, connection passwords and entered parameter values stay outside it. Reconnecting requires the same account and SQLite file contents or the PostgreSQL sign-in. See [project storage](docs/USER_GUIDE.md#what-gets-saved) for details.

## Architecture

```mermaid
flowchart LR
    api[qs-api] --> server[qs-server] --> engine[qs-engine]
    api -->|runtime| ui[qs-ui]
    api -.->|test| kit[qs-testkit]
    server -.->|test| kit
    engine -.->|test| kit
```

The browser calls `qs-api` over HTTP. The API invokes `qs-server` in the same JVM. Every query has one canonical form, a Calcite `SqlSelect`. It is saved as Calcite-dialect SQL, with the canvas layout stored next to it. The design view the browser shows and the SQL the database runs are both produced from that form.

| Module | Responsibility |
| --- | --- |
| [qs-engine](qs-engine) | Catalog metadata, design mapping, SQL validation and compilation, database dialects and read-only JDBC execution |
| [qs-server](qs-server) | Java application services, permissions, query processing, version storage, target adapters and audit |
| [qs-api](qs-api) | Quarkus REST resources, OIDC, runtime configuration and application packaging |
| [qs-ui](qs-ui) | React File menu, typed workspace client and both designers, packaged as static resources |
| [qs-testkit](qs-testkit) | Shared Northstar fixtures for SQLite and PostgreSQL. Its tests check Calcite and JDBC driver behaviour |

The [Access](qs-ui/src/main/resources/META-INF/resources/index.html) and [Unify](qs-ui/src/main/resources/META-INF/resources/unify.html) designers load the [shared bootstrap](qs-ui/src/main/resources/META-INF/resources/js/bootstrap.js). They share a [React File menu](qs-ui/src/frontend/FileMenu.tsx), [query tabs](qs-ui/src/frontend/QueryTabs.tsx) and a [TypeScript client](qs-ui/src/frontend/client.ts) for standalone query workspaces. Maven builds the Vite bundle for both pages. The rest of the designer, portable project handling and tours still use native ES modules.

### API

The [workspace contract](qs-api/src/main/resources/META-INF/openapi.yaml) is available at `/q/openapi?format=json`. A workspace is one database in one library, and holds any number of open queries. Each open query is an editor with a revision of its own. The server checks the user, project and connection on every request.

For a standalone database, each new, imported or opened query has its own [tab](docs/FUNCTIONAL_DESIGN.md#open-queries-in-tabs). Save acts on the selected query. Reloading restores the open tabs and the last selection, including designs, layouts and unfinished SQL acknowledged by the server. Run a query again to refresh its results. Projects and the demo still use a single editor outside this workspace.

Commands carry an operation ID and expected revision. Answer a prompt with its decision ID. Retry an interrupted command with the same ID and body. A successful save updates the editor and writes the query version and receipt in one transaction. A workspace and its open queries expire 24 hours after the last change, unless `qs.workspace.retention` says otherwise. Saved queries stay.

Every refusal after sign-in has the same form: a code, a message, the request ID, any diagnostics and whether trying again can help. The request ID is also in the `X-Request-ID` header, the server log and the audit log.

| Method and path | Purpose |
| --- | --- |
| `POST` or `GET /api/v1/workspaces` | Start a workspace on a connection, or list your own |
| `GET /api/v1/workspaces/{id}` | The connection, revision and a summary of each open query |
| `POST /api/v1/workspaces/{id}/editors` | Open a new query, a saved query or imported SQL |
| `POST /api/v1/workspaces/{id}/commands` | Close open queries. Nothing closes while one has changes you have not agreed to discard |
| `GET /api/v1/workspaces/{id}/editors/{editorId}` | One open query in full, with any pending prompt |
| `POST /api/v1/workspaces/{id}/editors/{editorId}/edits` | Make one change: a grid edit, applied or unfinished SQL, the layout, the title or the description |
| `POST /api/v1/workspaces/{id}/editors/{editorId}/commands` | Apply NEW, SAVE, SAVE_AS, OPEN, RENAMED, CANCEL, DISCARD or REVERT_SQL |
| `POST /api/v1/workspaces/{id}/editors/{editorId}/runs` | Run a preview of the query the server holds |
| `POST /api/v1/connections/{id}/sql:parse`, `/design:compile`, `/choices` or `/edits` | Parse, compile, list field and total choices, or edit a grid sent with the request |
| `GET /api/v1/connections/{id}/example` | SQL for the product example |
| `POST /api/v1/connections/{id}/runs` | Run a preview of the SQL or table sent with the request |
| `GET /api/connections` | Connections the user may use |
| `GET /api/connections/{id}/catalog` | Tables and views on a connection |
| `POST /api/connections/{id}/design:compile` | Design → canonical SQL, target SQL, result types, parameters, diagnostics |
| `POST /api/connections/{id}/design:add-source` | Add a table or saved query to a design, with automatic joins |
| `POST /api/connections/{id}/sql:parse` | SQL → design view, or the reason it can only be shown as SQL |
| `POST /api/connections/{id}/runs` | Run a preview |
| `DELETE /api/runs/{runId}` | Cancel a run owned by the caller |
| `POST /api/personal/attempts/{id}/commit`, `GET` or `DELETE /api/personal/attempts/{id}` | Publish a staged target set, inspect its outcome or abort it |
| `/api/queries`, `/api/queries/{id}/versions` | Saved queries and their versions |
| `GET /api/queries/revision`, `GET /api/queries/writes/{id}` | Check the library revision or recover the receipt for a query write |
| `POST /api/queries/restore`, `DELETE /api/queries/project` | Restore one project version or release a working copy |

See the [technical design](docs/TECHNICAL_DESIGN.md#api-contract-sketch) for the request and response bodies.

## Tech stack

- Java 25 (the Maven enforcer requires `[25,26)`)
- Apache Calcite 1.42
- Quarkus 4 (in `qs-api` only), plain JDBC with no ORM, Flyway
- SQLite and PostgreSQL JDBC drivers
- JUnit 6, AssertJ, jqwik (property tests), Playwright (browser tests), Testcontainers
- React, strict TypeScript, Vite, Zod, Vitest, React Testing Library and axe-core. Native modules use Node's built-in test runner.

## Prerequisites

- **JDK 25**
- **Maven 3.9+**
- **Docker**, running. Server integration tests use PostgreSQL containers. In `qs-api`, Quarkus Dev Services starts the application's PostgreSQL database and a Keycloak, and Testcontainers starts the PostgreSQL target database for the PostgreSQL tests.
- Maven installs Node.js 22.22.2 and npm 10.9.4 locally for `qs-ui`. Put Node.js 22.22.2 and npm on the `PATH` for manual npm commands and the browser coverage profile. Production serves the generated resources from Quarkus.

## Building and testing

```sh
mvn install                 # build every module and run all tests
mvn install -DskipTests     # build only; also skips the JavaScript tests
mvn -pl qs-engine -am test  # engine, golden SQL, property tests and test kit
mvn -pl qs-server -am test  # headless services and their dependencies
mvn -pl qs-ui test          # UI tests without Docker or Quarkus
mvn -pl qs-api -am test     # include HTTP and Chromium tests
```

To test the packaged application, run the following after `mvn install`. This launches the production jar locally with disposable databases and a test identity provider. Chromium uses File → New and Save on both pages, loses the save reply, reloads and checks the saved version.

```sh
mvn -pl qs-api surefire:test "-Dtest=PackagedDesignerIT"
```

Test and coverage reports go to `test-reports/`, in a folder for each module. Git ignores them and `mvn clean` leaves them alone. The next run replaces them, so copy any that you want to keep.

Once the dependencies have been downloaded, the normal build works offline (`mvn -o`).

### Backend coverage

Run from the repository root with JDK 25 and Docker. The first run downloads the coverage tools.

```sh
mvn -Pbackend-coverage verify
```

Open [the JaCoCo report](test-reports/backend/index.html) for the combined totals or select
`qs-engine`, `qs-server` or `qs-api` to inspect individual packages and source lines.
[XML](test-reports/backend/jacoco.xml) and [CSV](test-reports/backend/jacoco.csv) are available for automation.
The profile counts production Java code exercised by the standard Maven tests, including HTTP and
Chromium calls through Quarkus. The test kit, UI sources, optional property hunts and separately
launched packaged application are outside this report.

Each invocation uses fresh execution data under each module's `target/`. The API module combines
the three files during `verify`, so run the full reactor without test filters for a baseline.
If the build fails before that step, the previous report may still be on disk.

### Browser coverage

The JavaScript unit tests can be run alone from `qs-ui`:

```sh
npm ci --ignore-scripts     # once on a fresh checkout if Maven has not run
npm run build               # generate API types, check TypeScript, lint and bundle
npm run test:components     # client, React, accessibility and coverage
npm test                    # native module tests
npm run coverage            # unit tests with coverage
```

Run the full browser and discovery suites together. After Maven succeeds, the coverage command compares the Chromium captures with each route and method in the JUnit matrix. It then requires 100% line and within-line coverage across Chromium and Node for the native modules. Vitest measures the TypeScript client and React components separately. The output directories keep separate runs. Only the current run counts. Rerun Maven if the HTML, CSS or JavaScript has changed. A filtered run is useful for diagnosis and will fail the full matrix check.

```sh
mvn -o -pl qs-api -am test "-Dsurefire.failIfNoSpecifiedTests=false" "-Dtest=BrowserMatrixTest,ApiArchitectureTest,ServerArchitectureTest,dev.mars.querystudio.api.ui.*Test,dev.mars.querystudio.api.unifyui.*Test" "-Dui.js-coverage=target/js-coverage"
cd qs-ui && npm run browser-coverage
```

## Running the designer locally

1. From the project root, generate the SQLite files in **`samples/`**. This creates missing files and keeps existing ones. The folder survives `mvn clean`.

   ```sh
   mvn -pl qs-testkit compile org.codehaus.mojo:exec-maven-plugin:3.6.2:java "-Dexec.mainClass=dev.mars.querystudio.testkit.NorthstarDatabase"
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

The tour makes temporary server saves under the signed-in account. It removes only its own saved IDs on completion or Stop. Audit records remain. Check the results panel for any cleanup failure. The [coverage map](docs/IMPLEMENTATION_PLAN.md#automated-demo-coverage) distinguishes the walkthroughs from behaviours verified separately in Chromium.

## Configuration

Target databases and limits are set under the `qs.*` prefix ([QueryStudioConfig](qs-server/src/main/java/dev/mars/querystudio/server/infrastructure/QueryStudioConfig.java)):

| Key | Meaning | Default |
| --- | --- | --- |
| `qs.connections.<id>.name` | Name shown to users | — |
| `qs.connections.<id>.dialect` | `sqlite` or `postgresql` | — |
| `qs.connections.<id>.jdbc-url` | JDBC URL of the target database. Keep login parameters out of this URL. | — |
| `qs.connections.<id>.credentials.username` and `.credentials.password` | Set both from the deployment environment for a configured PostgreSQL login. Supplying only one fails configuration validation. | absent |
| `qs.connections.<id>.use-roles` | Groups that may see and design against the connection | nobody |
| `qs.connections.<id>.run-roles` | Groups that may also run queries on it | nobody |
| `qs.personal.roles` | Groups allowed to add and run personal databases | none in production, `user` in dev and test |
| `qs.personal.postgresql-servers` | Comma-separated approved endpoints such as `reports.example.org:5432` | none |
| `qs.personal.loopback` | Allow PostgreSQL on any loopback port | false in production, true in dev and test |
| `qs.workspace.retention` | How long open queries are kept after the last change | `PT24H` |
| `qs.run.max-rows` | Most rows a preview returns | `1000` |
| `qs.run.timeout` | Statement timeout | `PT30S` |
| `qs.run.max-per-user` | Most queries one user can run at once | `4` |
| `qs.pool.max-size` | Most open connections per target database | `8` |
| `qs.pool.acquisition-timeout` | How long a request waits for a connection | `PT5S` |
| `qs.dev.sign-in.enabled` / `.user` / `.roles` | Dev-mode sign-in (dev profile only) | `true` / `dev` / `user` |

Every `qs.*` key must be declared in `QueryStudioConfig`. An unknown key stops the server from starting.

The [single-instance configuration example](docs/operations/application.properties.example) separates the application database from a read-only reporting target. Resolve its placeholders through the deployment environment. Keep credentials and private keys outside version control. Review limits, target roles and audit retention with operations before staging. The [owner inventory](docs/operations/owner-inventory.sql) is for the DBA to run on a restricted restore of the application database at V7 or later. Keep the results private.

In production, also set the OIDC provider (`quarkus.oidc.auth-server-url`, `quarkus.oidc.client-id`, `quarkus.oidc.credentials.secret`) and the application database (`quarkus.datasource.jdbc.url`, `username`, `password`). See [application.properties](qs-api/src/main/resources/application.properties).

A program that calls the API with a bearer token needs a token issued for this application. Set up the provider to put the client ID in the token's `aud` claim, or set `quarkus.oidc.token.audience` to the name that it uses. The token must also have a `sub` claim. Any other token gets 401.

### Linking earlier work to accounts

Saved queries belong to the permanent ID of an account, which is the `sub` claim in its tokens. Earlier releases stored them under the user name. After the upgrade to database version 11, people do not see their earlier queries until an administrator links their former user name to their account. Do this before they sign in again.

1. Back up the application database. A link cannot be undone.
2. List the names that are waiting:

   ```sql
   SELECT name FROM former_owner WHERE account IS NULL;
   ```

3. Find each person's permanent ID in the identity provider. Check that the name was theirs when the queries were saved, because names can be reused.
4. Link the name:

   ```sql
   SELECT link_former_owner('alice', 'the permanent ID');
   ```

Someone who had several user names can have them all linked to one account. What earlier releases kept in the browser is not carried over: people set their designer options and pane sizes again, and **Recent files** and **Recent projects** start empty. Open earlier projects from their downloaded files.

## Project status

Delivery phases 0 to 6 are complete: design sign-off, spikes, the Calcite core on SQLite, the server and two-way SQL, the designer UI, PostgreSQL as a second database, and Access designer fidelity. The shared suite and the UI behaviour checklist pass on both databases.

Phase 6 (2026-12-12) added the 27 Access query designer behaviours that a comparison with Access found missing: shortcut menus read from Access itself, the grid's controls, Expression Builder, source aliases, one-at-a-time parameter prompts with declared types, column properties, designer options, Top Values as a percentage, Unique Records and crosstab queries. They are in the [UI concept specification](docs/FUNCTIONAL_DESIGN.md)'s checklist; the [technical design](docs/TECHNICAL_DESIGN.md) records how each is written in standard SQL.

The [production implementation plan](docs/IMPLEMENTATION_PLAN.md) tracks open UX, security and accessibility work, along with pilot, rollout and recovery criteria.

## Documentation

[User guide](docs/USER_GUIDE.md) · [Functional design](docs/FUNCTIONAL_DESIGN.md) · [Technical design](docs/TECHNICAL_DESIGN.md) · [Implementation plan](docs/IMPLEMENTATION_PLAN.md) · [Implementation record](docs/IMPLEMENTATION_RECORD.md)

The [documentation archive](docs/archive/) holds earlier handovers, comparisons, spike results and reviews.

## Contributing

- Work on `main` and push only when asked. Keep JavaScript line and within-line coverage at 100%.
- Use Java 25 and test observable behaviour with real implementations or purpose-built fixtures. Mocking frameworks are prohibited.
- Strict test-driven development: write a failing test first, then the code that makes it pass.
- Use Calcite's own models and APIs. Don't write your own versions of them.
- Grid cells hold standard SQL. The designer copies Access's workflow, not Access's SQL syntax.
- Quarkus runs only in `qs-api`. No ORM.
