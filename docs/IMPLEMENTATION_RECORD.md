# Query Studio implementation record

**Updated 2 January 2027**

This is the history of finished changes, with their commits, tests and checks. The [implementation plan](IMPLEMENTATION_PLAN.md) says what comes next. Each entry describes the code at the commits it names, so a later entry can replace an earlier one.

## Local qualification before step 4

**1 January 2027.** The [workflow inventory](operations/workflows.md) maps the current browser and Java responsibilities. The [runbook](operations/qualification.md) lists the remaining staging checks and decisions. P0 has three completed items. A5 stays open for the staging inventory and named decisions. No waiver, staging deployment or approval for step 4 was recorded.

### Local checks

The runbook's combined opt-in command passed all **17 checks** in 3 min 34 s through `0057d8e1`. The report is `test-reports/qualification/opt-in.log`. These checks are separate from the regression total. Local evidence is available for review. A pilot reviewer has yet to be assigned.

| Item | First failure or baseline | Implementation and evidence |
| --- | --- | --- |
| P0 and P3 keyboard, zoom and focus | `e23c541d` exposed a collapsed grid on all three routes at 125% tab zoom. | `58e80a1d` reserves space for the grid. `4a4b9fea`, `bcab671e` and `4ed5c4b3` exercise the keyboard and capture the two pages at real zoom. See `baseline/index.html`, `baseline/screen-states.csv` and `zoom/` under `test-reports/qualification`. |
| P3 validation, G8 and G9 | `diagnostic-red.log` showed two failed checks for a missing error description. | `66af150c` and `677cbe2e` associate a grid input with its message and remove the association after correction. All 28 selected grid cases passed in `diagnostic.log`. |
| N5 input latency | `baseline.log` measured one route with SQLite. | `174afd66` times both engines on three routes. See the measurements below. |
| P0 and P4 recovery | `restore-red.log` precedes the owner inventory. | `43981d3a`, `a45564b6` and `4f6ee014` test the [inventory](operations/owner-inventory.sql) and an isolated dump and restore. |
| P4 configured targets | `targets-red.log` reproduced rejection of separate target credentials. | `4392c03c` through `307917c1` support paired credentials, reject incomplete pairs and exercise a read-only PostgreSQL pool using the [deployment template](operations/application.properties.example). See `targets1.log` and `config-http.log`. |
| P4 readiness | `readiness-red.log` recorded the missing checks. | `f6d0e77b` and `2a464470` check the authenticated library revision separately from the target catalog. `readiness.log` records the local 200, 401 and 404 cases. The external deployment was not exercised. |

### Captures and focus expectations

Headless Chromium 159 on Windows captured 15 states for each designer at 1440 × 900 and 1280 × 720, plus 125% and 200% tab zoom on the 1280 × 720 viewport. All 120 viewport captures fit the document width. Another 30 full-page images show the narrow layout. The tab-zoom checks also exercise the explicit index route.

| Interaction | Expected focus |
| --- | --- |
| Start, open database and dismiss Add Tables | The initial document, then connection type, then Add Table after Escape. |
| Design, SQL, run and Save Query | F6 reaches the table heading and Field input. SQL View and Run retain focus after activation. Ctrl+S focuses the name input. Escape returns to the Field input that opened it. |
| Switch, retry and demo | The unsaved prompt opens on Close dialog. Cancellation preserves the existing design. Denied and failed opens return to the database button. A successful retry reaches table search. The demo chooser keeps focus on its button. |
| Conflict and schema change | Close dialog receives focus for the conflict. Escape returns to Save Query. After a schema change the alert is present and F6 reaches the canvas and grid. |
| Join menu | Shift+F10 focuses Join Properties. Escape returns to the join. Increased text spacing still permits F6 navigation into the grid. |

The [manual follow-up](archive/accessibility-audit.md#still-to-check-by-hand) remains open. Chromium emulation does not establish actual screen reader announcements, Windows contrast behaviour, native file selection or staging login.

### Local recovery

PostgreSQL 18 restored a V7 dump and migrated a separate database in 476 ms. A second restore stayed at V7 and took 224 ms. All three queries and five versions survived. One former owner was linked, one remained unresolved and the old audit event retained its original attribution. These fixture timings exclude backup creation. They give no production recovery guarantee. The previous binary, live owner mappings and reconciliation after new writes still require staging evidence.

### Regression and edit latency

**2 January 2027.** The isolated five-module run at `307917c19eaaed15b1e9c159b9181ae14b1ded17` passed **2,495 tests** including both packaged pages, with no retries, failures, errors or skips. The reactor took 53 min 21 s and the separate packaged run took 35.58 s. The counts were 80 fixture, 577 engine, 114 server, 311 native JavaScript, 33 component, 1,378 API and browser and two packaged tests. The build used JDK 25, Maven 3.9.11, Docker 29.10.2, Node 22.22.2 and Quarkus 4.0.1. Later changes were confined to tests and documentation.

| Coverage in the clean run | Branches | Lines | Methods |
| --- | ---: | ---: | ---: |
| Engine | 97.58% | 98.75% | 99.37% |
| Server | 97.89% | 97.03% | 98.79% |
| API | 100% | 98.63% | 97.37% |
| Backend | 3,288/3,363 (97.77%) | 4,581/4,674 (98.01%) | 1,152/1,166 (98.80%) |

The typed frontend covered all 198 branches, 223 lines, 276 statements and 83 functions. All 1,191 required browser cases ran, with 100% line and within-line coverage for the reported native modules. Those cases overlap the regression total. See `test-reports/backend/regression.txt`, `test-reports/qs-ui/browser-coverage.txt` and `test-reports/qualification`. The latter holds the logs, report archive, `query-studio-307917c1.zip` and `artifact.txt`. All 216 files in the application archive matched the build output. The artifact remains local.

A follow-up assertion in `24a02b24` checks that personal connections expose no configured credentials. The 771 fixture, engine and server tests passed again. The separate `server-followup.xml` confirms execution of the previously missed accessor. This rerun is excluded from the clean-build totals and coverage above.

The browser measured 21 edits after 10 warm-ups for each route and database. Both clocks stop when the updated criterion appears in the SQL. The N5 threshold applies to the median from Tab. Values are in milliseconds.

| Route | Database | First input median | First input p95 | Tab median | Tab p95 | Tab maximum |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| `/unify.html` | SQLite | 96.6 | 101.7 | 82.0 | 87.7 | 93.2 |
| `/unify.html` | PostgreSQL | 99.7 | 107.1 | 85.7 | 94.1 | 96.9 |
| `/index.html` | SQLite | 101.2 | 105.9 | 85.0 | 91.8 | 92.5 |
| `/index.html` | PostgreSQL | 99.5 | 108.8 | 84.3 | 93.7 | 95.1 |
| `/` | SQLite | 116.6 | 158.7 | 98.1 | 125.3 | 143.2 |
| `/` | PostgreSQL | 102.7 | 107.5 | 88.6 | 94.5 | 103.7 |

All six medians were below 200 ms. Separate HTTP measurements gave a median edit time of 14 ms on each fixture. Including SQL took 30 ms on SQLite, 33 ms on PostgreSQL and 31 ms on the large fixture. The results measure this local build with coverage enabled. They do not predict pilot latency under load.

## Step 3b · Standalone query tabs

**1 January 2027.** Both designer pages now use [QueryTabs](../qs-ui/src/frontend/QueryTabs.tsx) (`a2cd30d7`). The [workbench](../qs-ui/src/main/resources/META-INF/resources/js/ui/workbench.js) and [workspace controller](../qs-ui/src/main/resources/META-INF/resources/js/application/workspace.js) (`dc3a5f25`, `d8f07ea0`) keep each query's design, unfinished SQL and preview separate. Reload restores the acknowledged editors and selection. Results must be run again. A failed database switch or a cancelled Close All keeps every editor open. Replacing a version with unsaved changes requires the matching decision for that same saved query (`d735a13c`, `58060d8f`).

**Regression through `8368204f`.** The clean five-module run with JDK 25, `-Pbackend-coverage verify` and Chromium coverage passed 2,486 tests in 48 min 41 s without retries or skips. The separate packaged check initially expected an empty window after closing one of two tabs. It now verifies the original tab survives, closes it, reopens the saved query and checks its history. Both packaged pages passed, bringing the total to **2,488** across 80 fixture, 577 engine, 112 server, 311 native JavaScript, 33 component, 1,373 API and browser, and two packaged tests.

| Coverage scope | Result |
| --- | --- |
| JaCoCo backend | 3,287 of 3,363 branches (97.74%), 4,576 of 4,668 lines (98.03%) and 1,151 of 1,164 methods (98.88%). Includes the 27 workspace cases rerun with an additional assertion that an unnamed draft survives a refused replacement. |
| Typed frontend | All 198 branches, 223 lines, 276 statements and 83 functions in the Vitest report. |
| Native browser modules | All 1,191 required browser cases executed. Combined Node and Chromium coverage reached 100% of lines and code in every reported module. |

[QueryTabsCases](../qs-api/src/test/java/dev/mars/querystudio/api/browser/QueryTabsCases.java) and the [browser matrix](../qs-api/src/test/resources/browser-baseline.tsv) (`15d76025`, `c2a57cfa`) cover [T1–T14](FUNCTIONAL_DESIGN.md#query-tab-checks) with the saving, import and database-switch cases. All eight separate baseline runs (`e329debb`) captured the two-query state. The matrix, workspace rerun and captures add no extra tests to the total. Local evidence is in `test-reports/tabs`, `test-reports/backend` and `test-reports/qs-ui`.

**Scope.** Projects and demos still use a single editor. The staging and pilot decisions under P0 and the manual zoom, screen reader and latency checks remain open.

## A13 · Audit failure details

**1 January 2027.** [AuditLogTest](../qs-api/src/test/java/dev/mars/querystudio/api/AuditLogTest.java) at `f5a69cc5` reproduced two leaks. Invalid input could leave a name in the audit message and PostgreSQL could quote a rejected value. The test now exercises a failing cast in a preview and a crosstab heading read. Both retain the request ID, outcome and SQLSTATE `22P02` with no stored message.

Flyway V12 (`663eaec0`) adds nullable SQLSTATE and vendor code columns. The engine extracts structured codes from wrapped driver exceptions (`61c2f1d7`). Application services and the audit writer accept only these codes for failures. Existing messages remain in the database. Retention of historical records and treatment of literals in target SQL still require P2 decisions.

## Step 3b · Shared browser client

**1 January 2027.** The suite dependencies and lock file are pinned in `e2824df6` and `c965926c`. Both pages use the Unify theme provider for the React File menu (`759e0bc7`, `169f908e`). The shared [workspace client](../qs-ui/src/frontend/workspace.ts) and editor adapter (`fa7c7ef1`, `a4745808`) keep membership changes in order and give each editor its own revision and queue. The client rejects partial close replies and stale summaries cannot undo later edits.

[WorkspaceClientTest](../qs-api/src/test/java/dev/mars/querystudio/api/browser/WorkspaceClientTest.java) at `3610c57a` uses the shipped bundle over authenticated HTTP on both pages. It opens three queries, edits two, saves one, reloads and restores unfinished SQL. Close All reports one unsaved query and leaves all three open until discard is confirmed. This exercises the client directly. The visible tab strip, selection and keyboard behaviour still need T1–T14 qualification.

## P0 · Local evidence

**1 January 2027.** Windows 11, OpenJDK 25, Maven 3.9.11, Docker 29.10.2, Node 22.22.2 and npm 10.9.4. The clean build uses a Git export of the reactor, samples and documentation without either read-only prototype file.

**Regression at `413f8b9b`.** The five-module build with `-Pbackend-coverage verify` and Chromium coverage took 46 min 22 s. The packaged application check took another 44 s. All 2,446 tests passed without a retry, failure, error or skip. These comprise 80 fixture, 577 engine, 112 server, 297 native JavaScript, 32 component, 1,346 API and browser tests, and two packaged-page tests. The eight opt-in screen capture tests at `68afcfcb` also passed separately.

| Coverage scope | Result |
| --- | --- |
| JaCoCo backend | 3,276 of 3,351 branches (97.76%), 4,575 of 4,666 lines (98.05%), 1,154 of 1,164 methods (99.14%) |
| Typed frontend | All 170 branches and 172 lines in the Vitest report |
| Native browser modules | All 1,165 required browser cases executed. Combined unit and Chromium coverage reached 100% lines and code for every reported module, matching the earlier matrix. |

The local reports are `test-reports/backend/regression.txt`, `test-reports/backend/index.html`, `test-reports/qs-ui/browser-coverage.txt` and `test-reports/qs-ui/component-coverage/coverage-summary.json`. The browser matrix overlaps the regression total.

**Database isolation.** Two overlapping builds initially reused the same PostgreSQL application container. Flyway cleans the test schema on startup. This interfered with workspace ordering and browser tests. Commit `c5ffc809` disables Dev Services reuse in the test profile. The isolated rerun passed all 50 selected tests, including the original workspace ordering assertion and edit timing.

**Fixtures.** Both existing SQLite files retained their distinct SHA-256 prefixes (`747d550a` and `5b2aeac5`). Each contains Customers, OrderItems, Orders and Products. `NorthstarDatabaseTest` regenerates both files in a temporary directory and verifies preservation on a second invocation. `NorthstarConnection` starts a separate PostgreSQL target. The test identity provider issues Alice a user token and Vic a viewer token. `PermissionsTest` verifies that a viewer can design and cannot run.

**Screens and keyboard.** Run `mvn -pl qs-api -am test -Dtest=DesignerBaselineIT -Dsurefire.failIfNoSpecifiedTests=false` with the repository toolchain. [DesignerBaselineIT](../qs-api/src/test/java/dev/mars/querystudio/api/browser/DesignerBaselineIT.java) writes Chromium captures and focus metadata to `test-reports/p0` outside the build directories. Fourteen states on two pages at 1440 × 900, 1280 × 720, 1024 × 576 and 640 × 360 gave 112 viewport captures. No document exceeded its viewport width. The two smaller sizes approximate the space available at 125% and 200% zoom on a 1280 × 720 display.

At 640 × 360 the test also saves 28 full-page images to show the panes below the ribbon. The local review gallery is `test-reports/p0/index.html`. The focus and overflow table is `test-reports/p0/screen-states.csv`.

| Check | Observed focus and behaviour on both pages |
| --- | --- |
| Start, Open, empty design | The document body initially has focus. Open focuses the connection type. Escape from Add Tables returns to Add Table. |
| Design, SQL, results | F6 moves from search to the table heading and then the Field cell. SQL View and Run retain focus after activation. |
| Switch, conflict, drift, demo | The two prompts initially focus Close dialog. The drift capture reports the document body. The demo chooser keeps focus on the demo button. |
| Denied, failed, loading, retry | A simulated 403 or 502 leaves the original database selected and returns focus to the database button. During a delayed open a button has focus. A successful retry against PostgreSQL focuses table search. |

**Still open.** Check actual browser zoom, screen-reader announcements and keyboard focus when dismissing dialogs, especially after drift. In the narrow layout the ribbon fills the initial viewport. Verify that keyboard users can reach the panes below it. Inventory staging owners and versions, grants, personal uploads, identity and secrets providers and packaging. Record named owners, pilot access, concurrency, retention and recovery objectives. No waiver or pilot approval has been recorded.

## A11 · Edit speed

**23 December 2026.** An edit now has to reach the server before its SQL appears. `0320c96` times that over HTTP and in Chromium on `/unify.html`, each as the median of 21 edits after warming up, with nothing else running.

| From | Before | After `9d842d0` |
| --- | --- | --- |
| Leaving the cell to the new SQL, in the browser on SQLite | 155 ms, slowest 199 ms | 22 ms, slowest 27 ms |
| Sending the edit to having its SQL, over HTTP | about 30 ms on SQLite, PostgreSQL and the 1,000-table catalog, slowest 47 ms | not changed |

The page waited 120 ms before compiling, to group fast changes. Edits already go to the server one at a time, so `9d842d0` removes the wait. The limit in N5 is 200 ms.

**Found while checking.** The full browser run after `9d842d0` failed in two places where the page used something before it was ready. Tests for both are in `2cf889f`, and the fixes are in `6ba82f4`.

| Case | Cause | Correction |
| --- | --- | --- |
| G35 | Text being typed in Column Headings or Top Values was replaced when an earlier edit came back. | The text stays until it is entered or another query opens. |
| D23 | The demo chose a Total before that list had loaded. | The demo waits until a control is enabled, as a person has to. |

`2cf889f` also covers an import that reaches the server after another query was opened.

**Verification of A1 and A11 at `6ba82f4`.** JDK 25, Docker and Chromium on one Windows computer.

| Check | Result |
| --- | --- |
| Chromium, both pages, SQLite and PostgreSQL | 1,159 of 1,159 cases passed |
| Page JavaScript, browser and Node tests together | 100% of lines and branches |
| `qs-server` without HTTP | 43 passed |
| HTTP, contract and architecture | 155 passed |
| Node | 292 passed |
| Components | 25 passed, 100% coverage |
| Packaged application, built from a clean clone | 2 passed |

The engine modules have not changed since `53e3b47`, where their 559 tests passed. The timings in the table above were taken at `9d842d0`. The manual accessibility and release checks are still open.

## A1 · Save and Run use the server's copy

**23 December 2026.** For a standalone query, the page now sends only what changed. The server holds the only copy of the design, and Save and Run use it. Projects and the demo have no open query on the server and keep the older connection routes until step 4. The rules are in the [technical design](TECHNICAL_DESIGN.md#save-and-run-use-the-servers-copy-a1).

| Part | Failing test | Implementation |
| --- | --- | --- |
| Save | `bcf00d9`, `31cf9cf` | `19fa9ad` compiles the held grid when saving, and takes only a name and the layout from the page. |
| Opening a saved query | `cbfce8d` | `0fcb781` reads the saved SQL into a grid on the server and keeps that grid after a save. |
| Run on the server | `ad0e453` | `9128459` adds a route that runs an open query, stops the run when the query closes, and allows each user four runs at once (`qs.run.max-per-user`). |
| Run from the page | `cb769fb` | `a9dd46b` uses that route and sends no design. |
| Edits | `48d7193`, `bb242cf` | `35b78f1` replaces whole-draft writes with one edit request for grid changes, SQL, layout, title and description. The `/drafts` route and the `EDIT` command are gone. |

[WorkspaceTest](../qs-api/src/test/java/dev/mars/querystudio/api/WorkspaceTest.java) covers the routes, and [workspace.test.js](../qs-ui/src/test/js/workspace.test.js) covers what the page sends.

**Found while checking.** `35b78f1` broke Import SQL in a project and in the demo, which have no copy of the query on the server. The demo's own checks caught it. No test had imported SQL into a project, so `d25a6af` adds one in Node and one in the browser. `a077aae` is the fix.

## Step 3b · Many open queries in one workspace, server part

**23 December 2026.** One workspace now holds any number of open queries on one database. The pages still open one query in each workspace until the tab strip is built.

| Finding | Failing test | Implementation |
| --- | --- | --- |
| A2 · Actor in every use case | `ddbb858` | `9402d0e` passes the user, roles and project to every use case. [AccessHeadlessTest](../qs-server/src/test/java/dev/mars/querystudio/server/AccessHeadlessTest.java) covers refusals without HTTP. |
| A7, A10 · Workspaces, separate types, numbered storage, late retries | `1cb3c15`, `6bdf53d` | `206ed79` adds [Workspaces](../qs-server/src/main/java/dev/mars/querystudio/server/application/workspace/Workspaces.java), Flyway V9 and the HTTP routes. [WorkspacesHeadlessTest](../qs-server/src/test/java/dev/mars/querystudio/server/WorkspacesHeadlessTest.java) opens three queries, edits two, saves one, restarts and finds all three. [WorkspaceUpgradeTest](../qs-server/src/test/java/dev/mars/querystudio/server/WorkspaceUpgradeTest.java) reads a V8 draft and refuses a newer format without deleting it. |
| A9 · One error body, traceable request IDs, tested contract | `764729a` | `8fc885f` adds one failure body and puts the request ID in the header, the log and the audit event (Flyway V10). [ContractCheck](../qs-api/src/test/java/dev/mars/querystudio/api/ContractCheck.java) compares answers in the HTTP tests with `openapi.yaml`. |
| A8 · Enforced boundary | `9eb771d` | `98aadc2` moves sign-in to `bootstrap`. [ApiArchitectureTest](../qs-api/src/test/java/dev/mars/querystudio/api/ApiArchitectureTest.java) lists what `http` may use from the server, and fails on anything else and on entries nothing uses. |
| A4 · Test reports | `28ed3cc` | `53e3b47` writes the Maven, Node and Vitest reports to `test-reports/`, which `mvn clean` leaves alone and Git ignores. |
| A15 · Branch coverage of the client | Checked with a temporary untested file, which failed the build | `53e3b47` requires 80% of the branches in every `.ts` file in `qs-ui/src/frontend`, each file by itself. |

**Older failures.** A full run on the unchanged code at `2ffc164` ended with six failures and an error, from three causes. All three came from moving grid edits to the server on 21 December.

| Case | Cause | Correction |
| --- | --- | --- |
| D19 | The demo refused to start while an edit was still on its way to the server. | `50f8121`, with the tests in `89ce0b4`. The demo now waits for the edit. It still refuses while an edit waits for Retry. |
| C26 | A reload now restores the unsaved query, so closing the database asks about it. The test did not answer. Its leftover connection then failed C1 and C23. | `89ce0b4` answers the question. |
| `BrowserMatrixTest` | `a1a9b1d` renamed a C19 case, and the list of required cases kept the old name. | `89ce0b4` corrects the list. |

**Found while checking.** Three more places used the grid before an edit had come back from the server. They only showed under load.

| Case | Cause | Correction |
| --- | --- | --- |
| G35 | *Fill from data* lost its answer when chosen straight after typing Column Headings. | `29b538d`, with the test in `bdb1787`. |
| Parameters | The dialog said that the query had no parameters when opened straight after typing one. | `69f0dfa`, with the tests in `b2f6272`. |
| D9 | Three checks in the demo looked at the page before the edit was in it, and reported a failure. | `69f0dfa`, with the tests in `b2f6272`. D23 runs the walkthroughs that edit a grid with every edit answered 250 ms late. |
| D23 | The demo checked the SQL while it still showed the SQL of an earlier edit. This needs slow edits and a fast compile, so it failed in the full run and passed alone. | `e6e4b08`, with the test in `26f1ef3`, which compiles the design once before it slows the edits down. |

**Untested page code.** The page coverage check needs every line and branch to run, and ten places did not. `4ccdede` adds Node tests for them. They cover Copy, Export, File Save and *Fill from data* while an edit waits for Retry, the retry when the browser is back online, and replies that arrive after another query was opened. Each test was seen to fail with its line removed.

**Verification at `e6e4b08`.** JDK 25, Docker and Chromium on one Windows computer.

| Check | Result |
| --- | --- |
| Chromium, both pages, SQLite and PostgreSQL | 1,153 of 1,153 cases passed |
| Page JavaScript, browser and Node tests together | 100% of lines and branches |
| `qs-server` without HTTP | 41 passed |
| HTTP, contract and architecture | 138 passed |
| Node | 276 passed |
| Components | 22 passed, 100% coverage |
| Packaged application, built from a clean clone | 2 passed |

The 559 tests of the engine modules passed at `53e3b47`, and those modules have not changed since. The manual accessibility and release checks are still open.

## Steps 1 to 3 · 21 and 22 December 2026

| Change | Failing test | Implementation and evidence |
| --- | --- | --- |
| Remove persistence and engine dependencies from HTTP handlers | `8117b62`, `5b29d92` | `c65a089` introduced [SavedQueries](../qs-server/src/main/java/dev/mars/querystudio/server/application/queries/SavedQueries.java). [Headless tests](../qs-server/src/test/java/dev/mars/querystudio/server/SavedQueriesHeadlessTest.java) use migrated PostgreSQL storage and a real SQLite target. |
| Split server, API and UI builds | `7bb0bff` | `77db38e` separated the artifacts. The [server rules](../qs-server/src/test/java/dev/mars/querystudio/server/ServerArchitectureTest.java) and [API rules](../qs-api/src/test/java/dev/mars/querystudio/api/ApiArchitectureTest.java) inspect the classpath and compiled references. |
| Verify the packaged File menu | Existing journey extended in `8fdac52` | [PackagedDesignerIT](../qs-api/src/test/java/dev/mars/querystudio/api/browser/PackagedDesignerIT.java) signs into both pages, creates a query, adds Customers.city, saves through File, drops the response, reloads, reopens and counts versions. |
| Move status codes and Server-Timing formatting into the API | `271f117` | `4979311` uses application reasons, preview outcomes and elapsed nanoseconds in the server. |
| Recover committed saves across schema changes | `a83728c` | `2b4b9f2` checks permissions and scoped V7 receipts before recompiling. A changed request using an existing key returns a conflict. |

**Verification at `2b4b9f2`.** The initial smoke run at `3f89475` passed 18 Java and browser checks plus 245 Node tests. The split build passed 11 server tests, 116 API and architecture checks, 24 selected Chromium cases and 245 Node tests. A clean source copy built all reactor packages with tests skipped for that packaging pass. The resulting application then passed two packaged Chromium cases on localhost using disposable PostgreSQL, SQLite and the test identity provider. Inspection found 90 Java classes and seven migrations in the server jar, 26 HTTP classes in the API jar and 47 browser assets in the UI jar. The full Chromium coverage matrix and human release checks remain outstanding for this revision.

**Step 2 · Standalone queries.** The headless test in `8ce660c` drove the [Java editor](../qs-server/src/main/java/dev/mars/querystudio/server/application/workspace/Editors.java) and Flyway V8 in `8a28d2c`. The [HTTP tests](../qs-api/src/test/java/dev/mars/querystudio/api/WorkspaceTest.java) and [OpenAPI contract](../qs-api/src/main/resources/META-INF/openapi.yaml) followed in `2d0c5e4` and `a2fddb7`. Both pages use the [shared menu](../qs-ui/src/frontend/FileMenu.tsx) and [typed client](../qs-ui/src/frontend/client.ts) from `c83bc66`. The regression in `80657f3` and fix in `c47bf67` protect edits made during a delayed Discard.

**Verification through `c47bf67`.** Both packaged Chromium journeys passed. The real API rejected a stale revision, the design remained visible, and the retry saved Customers.city once despite an interrupted response. Reloading and reopening showed one version. HTTP tests also covered concurrent delivery, scope isolation and expiry. During this step both themes passed the SQLite saving and project suites, selected PostgreSQL saves and the four-row Seattle checks. The final build reran the affected New and Save cases, 250 native tests and eight Vitest cases. Full browser coverage, manual accessibility and rollout checks remain open.

**Step 3 · Designer and execution.** [DesignerHeadlessTest](../qs-server/src/test/java/dev/mars/querystudio/server/DesignerHeadlessTest.java) in `d14ebe0` drove the Java-only Seattle journey in `c274d47`. It loads real Northstar databases, builds the join and totals grid, parses the compiled SQL back into a design and compares the four rows with direct JDBC results on SQLite and PostgreSQL. The [grid trace](../qs-server/src/test/resources/grid-trace.json) is shared by the Java reducer and the browser adapter tests.

The [Java grid operations](../qs-server/src/main/java/dev/mars/querystudio/server/application/design/DesignEdits.java) and [preview service](../qs-server/src/main/java/dev/mars/querystudio/server/application/preview/PreviewService.java) in `78723bf` serve both pages through the [designer API](../qs-api/src/main/java/dev/mars/querystudio/api/http/DesignerResource.java). The [client](../qs-ui/src/frontend/designer.ts) in `999d62a` validates successful edit, example and row responses. A user can cancel only a run belonging to the same account and project. The server resolves the race between cancellation and completion before publishing rows. The browser rejects replies for a different run, visit or editor.

**Step 3 verification.** The [delayed edit test](../qs-api/src/test/java/dev/mars/querystudio/api/browser/GridCases.java) in `2f6d1d0` reproduced a field being submitted mid-word when another edit completed. The [grid view](../qs-ui/src/main/resources/META-INF/resources/js/ui/surfaces.js) in `bebc461` retains the active input and caret during unrelated updates. All 63 grid cases passed on each theme in Chromium. The same build passed 16 selected server tests, 259 native JavaScript tests and 10 TypeScript tests.

Both themes returned four Seattle rows on both Northstar SQLite samples and PostgreSQL. One of 284 API and browser cases failed when a saved query was dragged before New returned. The [browser helper](../qs-api/src/test/java/dev/mars/querystudio/api/browser/BrowserTest.java) in `ba72821` now waits for Add Tables or the discard decision. All 104 follow-up checks passed, including the failed case on both themes. Both packaged File menu tests verified that New, a stale save attempt, a lost response after commit and reopening produced exactly one saved version.

**Step 3 · Standalone grid recovery.** The restart, transport and reload tests in `1267693` drove [GridEditor](../qs-server/src/main/java/dev/mars/querystudio/server/application/workspace/GridEditor.java) and the [workspace API](../qs-api/src/main/java/dev/mars/querystudio/api/http/WorkspaceResource.java) in `6c6542f`. File and grid commands share the editor revision, owner and project checks, transaction and retry receipts in the existing V8 tables. A changed grid invalidates the previous SQL draft. A no-op preserves the revision and current results. Saving still requires the current SQL and creates a separate library version.

Standalone grid commands at `POST /api/v1/workspaces/{id}/edits` operate on the server copy, with a seed for an initial or replaced design. The tab keeps the opaque editor ID in session storage. On reload the client rechecks the connection and access, reads the last acknowledged grid, fetches source metadata and restores column identities, criteria and layout. The editor expires after 24 hours without a committed command. Closing the tab or disabling session storage can remove the recovery link earlier.

**Verification at `950e373`.** All 18 selected server tests, 261 native JavaScript tests, 13 TypeScript tests, 203 integrated API and browser checks and two packaged File menu tests passed. The integrated run included 66 grid checks on each theme. [G34–G36](../qs-api/src/test/java/dev/mars/querystudio/api/browser/GridCases.java) cover reload, Cancel, Discard, retry after a temporary outage and saving a recovered edit as version 2 of the original query.

**Step 3 · Changes outside the grid.** The failing tests in `d4203ea` drove the [Java draft operation](../qs-server/src/main/java/dev/mars/querystudio/server/application/workspace/GridEditor.java) and [HTTP contract](../qs-api/src/main/resources/META-INF/openapi.yaml) in `661b857`. A standalone editor posts its working copy to `/api/v1/workspaces/{id}/drafts` after adding or renaming a source, applying or importing SQL, or changing the layout or properties. Title and description edits wait 250 ms after typing. The [client queue](../qs-ui/src/main/resources/META-INF/resources/js/application/grid.js) reads the result of earlier grid edits before sending each update. Grid edits, draft updates and File commands share an editor revision. Only Save creates a library version. Java parses Top Values and crosstab headings and applies Output All Fields on both themes.

**Verification through `894aadb`.** Passed 19 server checks, 31 HTTP and architecture checks, 262 native JavaScript tests and 14 TypeScript tests. The 98-case integrated run and 40-case follow-up overlap. Both passed, as did both packaged File menu tests. [G38](../qs-api/src/test/java/dev/mars/querystudio/api/browser/GridCases.java) reloads separately after adding a table, moving it, editing the description and changing query options. [S11](../qs-api/src/test/java/dev/mars/querystudio/api/browser/OutputCases.java) restores applied SQL in both design and SQL-only forms. The Seattle demo returned four rows on both SQLite samples and PostgreSQL in both themes.

**Step 3 · Unfinished SQL.** The [restart test](../qs-server/src/test/java/dev/mars/querystudio/server/DesignerHeadlessTest.java) and [HTTP tests](../qs-api/src/test/java/dev/mars/querystudio/api/WorkspaceTest.java) drove the pending SQL state in `aa16f72`. If SQL remains unfinished after the typing pause or an apply attempt, the standalone workspace retains the exact input separately from the last applied design. Reload reopens the SQL editor without running the text. Java refuses Save and replacement of the compiled draft until the user applies a correction or presses Escape. The `REVERT_SQL` command preserves the prior design and whether it already had unsaved changes. Clearing the input is distinct from discarding it.

**Interrupted writes.** The [typed client](../qs-ui/src/frontend/client.ts) retains the request ID, body and expected revision for an uncertain grid or draft write. The status bar offers Retry, and the browser also retries when it reports a return to the network. Subsequent edits wait behind the interrupted write. Reload can restore only the last server acknowledgement reachable by the tab. Closing or reloading a disconnected tab can lose queued changes. The browser holds these in memory and stores no SQL in session storage. Existing Save receipts still reconcile interrupted library writes separately.

**Verification through `1453bab`.** The 19 selected Java server checks, 264 native JavaScript tests and 15 TypeScript tests passed. The 89-case integrated run and 49-case follow-up overlap. Both passed, as did both packaged File menu tests. [S12](../qs-api/src/test/java/dev/mars/querystudio/api/browser/OutputCases.java) verified reload, Escape, replay after a committed write returned a simulated 503, and saving the corrected query with exactly two versions in both themes. The Seattle demo returned four rows on SQLite and PostgreSQL.

**Step 3 · Field and Total menus.** The failing tests in `487f19d` drove [GridChoices](../qs-server/src/main/java/dev/mars/querystudio/server/application/design/GridChoices.java) and the [connection API](../qs-api/src/main/java/dev/mars/querystudio/api/http/DesignerResource.java) in `d3cfc7d`. Java reads the current connection and scoped saved queries. It supplies each source's fields, the qualified list for unbound cells, and the allowed aggregate identifiers. It rejects unsupported Total commands without advancing the editor revision. Changing a field keeps a compatible total and resets an incompatible one to Group By. Expressions retain the full menu pending SQL validation. Java also handles the Show rule on Where columns.

The [client](../qs-ui/src/main/resources/META-INF/resources/js/application/choices.js) in `3b840ab` followed the failing client and browser tests in `1103327` and `20cb5e6`. Both themes request the menus on first use. They share the response while the connection visit, editor, catalog, project client and ordered sources stay the same. Menu data stays out of saved queries, drafts and project files. A change to the underlying database can make an open menu stale until the next catalog reload. Java checks the actual column types again on a Total edit. The regression in `f1d36b0` and fix in `151bd51` cover returning to a source after an intervening SQL edit invalidates a pending lookup.

**Verification through `1f25205`.** [G39–G41](../qs-api/src/test/java/dev/mars/querystudio/api/browser/GridCases.java) cover reopening a failed field list, switching field types after reload, keyboard selection during a slow lookup and Retry totals. The last two failed on both themes in `ce8c199` before the fix. The final run passed 20 selected Java server checks, 263 native JavaScript tests, 16 TypeScript tests, 227 integrated checks including all 70 grid cases on each theme, and two packaged File menu journeys. The Seattle demo produced the four expected rows on both SQLite files and PostgreSQL. The interrupted draft test logged a closed connection during the simulated outage and passed its recovery assertions. Local JDK 25, Docker and Chromium logs are in `target/choice-server.log`, `target/choice-final.log` and `target/choice-package.log`. Full P3 and human release checks remain open.

**Step 3 · Source additions and aliases.** The Java, HTTP and client tests in `92b257f` drove [SourceEdits](../qs-server/src/main/java/dev/mars/querystudio/server/application/design/SourceEdits.java) and the workspace command path in `2e8e1ca`. Both `ADD_SOURCE` and `RENAME_SOURCE` share the grid queue with field edits. The server assigns aliases, computes joins and rewrites references while preserving unfinished cells, declared parameters, criterion rows and stable column IDs. Java moves the stored layout with an alias. A standalone editor commits the change and its new revision together. Card metadata is returned to the caller and excluded from the stored draft. A duplicate delivery reads the current metadata in the caller's scope.

**Verification at `70dd0e1`.** [G42](../qs-api/src/test/java/dev/mars/querystudio/api/browser/GridCases.java) failed on both themes in `a1a9b1d`. After a successful server commit followed by an interrupted response, Retry now delivers the same command and reloading shows exactly one usable card. [C19](../qs-api/src/test/java/dev/mars/querystudio/api/browser/ChoosingADatabaseCases.java) checks that switching waits for a pending source before asking whether to discard it. Passed 21 selected server checks, 263 native JavaScript tests, 18 TypeScript tests and 80 integrated checks. These include both themes, renaming a joined table and opening the saved alias again.

**Step 3 · SQL and working copies.** The server, HTTP and client failures in `464c3b6` drove the [working SQL parser](../qs-server/src/main/java/dev/mars/querystudio/server/application/design/SqlService.java), [compiler input](../qs-server/src/main/java/dev/mars/querystudio/server/application/design/DesignJson.java) and [typed responses](../qs-ui/src/frontend/designer.ts) in `da1b0fe`. The browser sends the complete working grid without card positions, field metadata or column formatting. Java collects populated cells, omits inactive options and maps compiler diagnostics to the original IDs. Parsing SQL allocates new IDs after the last issued number and binds criteria to them. Reload preserves the stored IDs. Java reports the sequence for subsequent edits even if the highest numbered column is removed. The legacy parse and compile routes still accept their previous payloads.

**Verification at `da1b0fe`.** On JDK 25, Docker and Chromium, 22 selected server checks, 264 native JavaScript tests, 19 TypeScript tests and 281 integrated checks passed. These cover all 71 grid cases per theme, 32 selected SQL and output cases per theme, the SQLite walkthroughs, switching and the four-row Seattle comparison. Both packaged File menu tests passed. They create a query, recover from a stale revision and an interrupted Save response, then reopen the query and check for a single version. Six additional PostgreSQL checks passed across both themes, covering the full demo walkthroughs, renaming a source and recovery from a lost addition response. Local reports are in `target/working-server.log`, `target/working-integrated.log`, `target/working-package.log` and `target/working-pg.log`.
