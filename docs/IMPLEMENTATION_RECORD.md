# Query Studio implementation record

**Updated 23 December 2026**

This is the history of finished changes, with their commits, tests and checks. The [implementation plan](IMPLEMENTATION_PLAN.md) says what comes next. Each entry describes the code at the commits it names, so a later entry can replace an earlier one.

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

[WorkspaceTest](../qs-api/src/test/java/com/unify/querystudio/server/WorkspaceTest.java) covers the routes, and [workspace.test.js](../qs-ui/src/test/js/workspace.test.js) covers what the page sends.

**Found while checking.** `35b78f1` broke Import SQL in a project and in the demo, which have no copy of the query on the server. The demo's own checks caught it. No test had imported SQL into a project, so `d25a6af` adds one in Node and one in the browser. `a077aae` is the fix.

## Step 3b · Many open queries in one workspace, server part

**23 December 2026.** One workspace now holds any number of open queries on one database. The pages still open one query in each workspace until the tab strip is built.

| Finding | Failing test | Implementation |
| --- | --- | --- |
| A2 · Actor in every use case | `ddbb858` | `9402d0e` passes the user, roles and project to every use case. [AccessHeadlessTest](../qs-server/src/test/java/com/unify/querystudio/server/AccessHeadlessTest.java) covers refusals without HTTP. |
| A7, A10 · Workspaces, separate types, numbered storage, late retries | `1cb3c15`, `6bdf53d` | `206ed79` adds [Workspaces](../qs-server/src/main/java/com/unify/querystudio/server/application/workspace/Workspaces.java), Flyway V9 and the HTTP routes. [WorkspacesHeadlessTest](../qs-server/src/test/java/com/unify/querystudio/server/WorkspacesHeadlessTest.java) opens three queries, edits two, saves one, restarts and finds all three. [WorkspaceUpgradeTest](../qs-server/src/test/java/com/unify/querystudio/server/WorkspaceUpgradeTest.java) reads a V8 draft and refuses a newer format without deleting it. |
| A9 · One error body, traceable request IDs, tested contract | `764729a` | `8fc885f` adds one failure body and puts the request ID in the header, the log and the audit event (Flyway V10). [ContractCheck](../qs-api/src/test/java/com/unify/querystudio/server/ContractCheck.java) compares answers in the HTTP tests with `openapi.yaml`. |
| A8 · Enforced boundary | `9eb771d` | `98aadc2` moves sign-in to `bootstrap`. [ApiArchitectureTest](../qs-api/src/test/java/com/unify/querystudio/server/ApiArchitectureTest.java) lists what `http` may use from the server, and fails on anything else and on entries nothing uses. |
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
| Remove persistence and engine dependencies from HTTP handlers | `8117b62`, `5b29d92` | `c65a089` introduced [SavedQueries](../qs-server/src/main/java/com/unify/querystudio/server/application/queries/SavedQueries.java). [Headless tests](../qs-server/src/test/java/com/unify/querystudio/server/SavedQueriesHeadlessTest.java) use migrated PostgreSQL storage and a real SQLite target. |
| Split server, API and UI builds | `7bb0bff` | `77db38e` separated the artifacts. The [server rules](../qs-server/src/test/java/com/unify/querystudio/server/ServerArchitectureTest.java) and [API rules](../qs-api/src/test/java/com/unify/querystudio/server/ApiArchitectureTest.java) inspect the classpath and compiled references. |
| Verify the packaged File menu | Existing journey extended in `8fdac52` | [PackagedDesignerIT](../qs-api/src/test/java/com/unify/querystudio/server/browser/PackagedDesignerIT.java) signs into both pages, creates a query, adds Customers.city, saves through File, drops the response, reloads, reopens and counts versions. |
| Move status codes and Server-Timing formatting into the API | `271f117` | `4979311` uses application reasons, preview outcomes and elapsed nanoseconds in the server. |
| Recover committed saves across schema changes | `a83728c` | `2b4b9f2` checks permissions and scoped V7 receipts before recompiling. A changed request using an existing key returns a conflict. |

**Verification at `2b4b9f2`.** The initial smoke run at `3f89475` passed 18 Java and browser checks plus 245 Node tests. The split build passed 11 server tests, 116 API and architecture checks, 24 selected Chromium cases and 245 Node tests. A clean source copy built all reactor packages with tests skipped for that packaging pass. The resulting application then passed two packaged Chromium cases on localhost using disposable PostgreSQL, SQLite and the test identity provider. Inspection found 90 Java classes and seven migrations in the server jar, 26 HTTP classes in the API jar and 47 browser assets in the UI jar. The full Chromium coverage matrix and human release checks remain outstanding for this revision.

**Step 2 · Standalone queries.** The headless test in `8ce660c` drove the [Java editor](../qs-server/src/main/java/com/unify/querystudio/server/application/workspace/Editors.java) and Flyway V8 in `8a28d2c`. The [HTTP tests](../qs-api/src/test/java/com/unify/querystudio/server/WorkspaceTest.java) and [OpenAPI contract](../qs-api/src/main/resources/META-INF/openapi.yaml) followed in `2d0c5e4` and `a2fddb7`. Both pages use the [shared menu](../qs-ui/src/frontend/FileMenu.tsx) and [typed client](../qs-ui/src/frontend/client.ts) from `c83bc66`. The regression in `80657f3` and fix in `c47bf67` protect edits made during a delayed Discard.

**Verification through `c47bf67`.** Both packaged Chromium journeys passed. The real API rejected a stale revision, the design remained visible, and the retry saved Customers.city once despite an interrupted response. Reloading and reopening showed one version. HTTP tests also covered concurrent delivery, scope isolation and expiry. During this step both themes passed the SQLite saving and project suites, selected PostgreSQL saves and the four-row Seattle checks. The final build reran the affected New and Save cases, 250 native tests and eight Vitest cases. Full browser coverage, manual accessibility and rollout checks remain open.

**Step 3 · Designer and execution.** [DesignerHeadlessTest](../qs-server/src/test/java/com/unify/querystudio/server/DesignerHeadlessTest.java) in `d14ebe0` drove the Java-only Seattle journey in `c274d47`. It loads real Northstar databases, builds the join and totals grid, parses the compiled SQL back into a design and compares the four rows with direct JDBC results on SQLite and PostgreSQL. The [grid trace](../qs-server/src/test/resources/grid-trace.json) is shared by the Java reducer and the browser adapter tests.

The [Java grid operations](../qs-server/src/main/java/com/unify/querystudio/server/application/design/DesignEdits.java) and [preview service](../qs-server/src/main/java/com/unify/querystudio/server/application/preview/PreviewService.java) in `78723bf` serve both pages through the [designer API](../qs-api/src/main/java/com/unify/querystudio/server/http/DesignerResource.java). The [client](../qs-ui/src/frontend/designer.ts) in `999d62a` validates successful edit, example and row responses. A user can cancel only a run belonging to the same account and project. The server resolves the race between cancellation and completion before publishing rows. The browser rejects replies for a different run, visit or editor.

**Step 3 verification.** The [delayed edit test](../qs-api/src/test/java/com/unify/querystudio/server/browser/GridCases.java) in `2f6d1d0` reproduced a field being submitted mid-word when another edit completed. The [grid view](../qs-ui/src/main/resources/META-INF/resources/js/ui/surfaces.js) in `bebc461` retains the active input and caret during unrelated updates. All 63 grid cases passed on each theme in Chromium. The same build passed 16 selected server tests, 259 native JavaScript tests and 10 TypeScript tests.

Both themes returned four Seattle rows on both Northstar SQLite samples and PostgreSQL. One of 284 API and browser cases failed when a saved query was dragged before New returned. The [browser helper](../qs-api/src/test/java/com/unify/querystudio/server/browser/BrowserTest.java) in `ba72821` now waits for Add Tables or the discard decision. All 104 follow-up checks passed, including the failed case on both themes. Both packaged File menu tests verified that New, a stale save attempt, a lost response after commit and reopening produced exactly one saved version.

**Step 3 · Standalone grid recovery.** The restart, transport and reload tests in `1267693` drove [GridEditor](../qs-server/src/main/java/com/unify/querystudio/server/application/workspace/GridEditor.java) and the [workspace API](../qs-api/src/main/java/com/unify/querystudio/server/http/WorkspaceResource.java) in `6c6542f`. File and grid commands share the editor revision, owner and project checks, transaction and retry receipts in the existing V8 tables. A changed grid invalidates the previous SQL draft. A no-op preserves the revision and current results. Saving still requires the current SQL and creates a separate library version.

Standalone grid commands at `POST /api/v1/workspaces/{id}/edits` operate on the server copy, with a seed for an initial or replaced design. The tab keeps the opaque editor ID in session storage. On reload the client rechecks the connection and access, reads the last acknowledged grid, fetches source metadata and restores column identities, criteria and layout. The editor expires after 24 hours without a committed command. Closing the tab or disabling session storage can remove the recovery link earlier.

**Verification at `950e373`.** All 18 selected server tests, 261 native JavaScript tests, 13 TypeScript tests, 203 integrated API and browser checks and two packaged File menu tests passed. The integrated run included 66 grid checks on each theme. [G34–G36](../qs-api/src/test/java/com/unify/querystudio/server/browser/GridCases.java) cover reload, Cancel, Discard, retry after a temporary outage and saving a recovered edit as version 2 of the original query.

**Step 3 · Changes outside the grid.** The failing tests in `d4203ea` drove the [Java draft operation](../qs-server/src/main/java/com/unify/querystudio/server/application/workspace/GridEditor.java) and [HTTP contract](../qs-api/src/main/resources/META-INF/openapi.yaml) in `661b857`. A standalone editor posts its working copy to `/api/v1/workspaces/{id}/drafts` after adding or renaming a source, applying or importing SQL, or changing the layout or properties. Title and description edits wait 250 ms after typing. The [client queue](../qs-ui/src/main/resources/META-INF/resources/js/application/grid.js) reads the result of earlier grid edits before sending each update. Grid edits, draft updates and File commands share an editor revision. Only Save creates a library version. Java parses Top Values and crosstab headings and applies Output All Fields on both themes.

**Verification through `894aadb`.** Passed 19 server checks, 31 HTTP and architecture checks, 262 native JavaScript tests and 14 TypeScript tests. The 98-case integrated run and 40-case follow-up overlap. Both passed, as did both packaged File menu tests. [G38](../qs-api/src/test/java/com/unify/querystudio/server/browser/GridCases.java) reloads separately after adding a table, moving it, editing the description and changing query options. [S11](../qs-api/src/test/java/com/unify/querystudio/server/browser/OutputCases.java) restores applied SQL in both design and SQL-only forms. The Seattle demo returned four rows on both SQLite samples and PostgreSQL in both themes.

**Step 3 · Unfinished SQL.** The [restart test](../qs-server/src/test/java/com/unify/querystudio/server/DesignerHeadlessTest.java) and [HTTP tests](../qs-api/src/test/java/com/unify/querystudio/server/WorkspaceTest.java) drove the pending SQL state in `aa16f72`. If SQL remains unfinished after the typing pause or an apply attempt, the standalone workspace retains the exact input separately from the last applied design. Reload reopens the SQL editor without running the text. Java refuses Save and replacement of the compiled draft until the user applies a correction or presses Escape. The `REVERT_SQL` command preserves the prior design and whether it already had unsaved changes. Clearing the input is distinct from discarding it.

**Interrupted writes.** The [typed client](../qs-ui/src/frontend/client.ts) retains the request ID, body and expected revision for an uncertain grid or draft write. The status bar offers Retry, and the browser also retries when it reports a return to the network. Subsequent edits wait behind the interrupted write. Reload can restore only the last server acknowledgement reachable by the tab. Closing or reloading a disconnected tab can lose queued changes. The browser holds these in memory and stores no SQL in session storage. Existing Save receipts still reconcile interrupted library writes separately.

**Verification through `1453bab`.** The 19 selected Java server checks, 264 native JavaScript tests and 15 TypeScript tests passed. The 89-case integrated run and 49-case follow-up overlap. Both passed, as did both packaged File menu tests. [S12](../qs-api/src/test/java/com/unify/querystudio/server/browser/OutputCases.java) verified reload, Escape, replay after a committed write returned a simulated 503, and saving the corrected query with exactly two versions in both themes. The Seattle demo returned four rows on SQLite and PostgreSQL.

**Step 3 · Field and Total menus.** The failing tests in `487f19d` drove [GridChoices](../qs-server/src/main/java/com/unify/querystudio/server/application/design/GridChoices.java) and the [connection API](../qs-api/src/main/java/com/unify/querystudio/server/http/DesignerResource.java) in `d3cfc7d`. Java reads the current connection and scoped saved queries. It supplies each source's fields, the qualified list for unbound cells, and the allowed aggregate identifiers. It rejects unsupported Total commands without advancing the editor revision. Changing a field keeps a compatible total and resets an incompatible one to Group By. Expressions retain the full menu pending SQL validation. Java also handles the Show rule on Where columns.

The [client](../qs-ui/src/main/resources/META-INF/resources/js/application/choices.js) in `3b840ab` followed the failing client and browser tests in `1103327` and `20cb5e6`. Both themes request the menus on first use. They share the response while the connection visit, editor, catalog, project client and ordered sources stay the same. Menu data stays out of saved queries, drafts and project files. A change to the underlying database can make an open menu stale until the next catalog reload. Java checks the actual column types again on a Total edit. The regression in `f1d36b0` and fix in `151bd51` cover returning to a source after an intervening SQL edit invalidates a pending lookup.

**Verification through `1f25205`.** [G39–G41](../qs-api/src/test/java/com/unify/querystudio/server/browser/GridCases.java) cover reopening a failed field list, switching field types after reload, keyboard selection during a slow lookup and Retry totals. The last two failed on both themes in `ce8c199` before the fix. The final run passed 20 selected Java server checks, 263 native JavaScript tests, 16 TypeScript tests, 227 integrated checks including all 70 grid cases on each theme, and two packaged File menu journeys. The Seattle demo produced the four expected rows on both SQLite files and PostgreSQL. The interrupted draft test logged a closed connection during the simulated outage and passed its recovery assertions. Local JDK 25, Docker and Chromium logs are in `target/choice-server.log`, `target/choice-final.log` and `target/choice-package.log`. Full P3 and human release checks remain open.

**Step 3 · Source additions and aliases.** The Java, HTTP and client tests in `92b257f` drove [SourceEdits](../qs-server/src/main/java/com/unify/querystudio/server/application/design/SourceEdits.java) and the workspace command path in `2e8e1ca`. Both `ADD_SOURCE` and `RENAME_SOURCE` share the grid queue with field edits. The server assigns aliases, computes joins and rewrites references while preserving unfinished cells, declared parameters, criterion rows and stable column IDs. Java moves the stored layout with an alias. A standalone editor commits the change and its new revision together. Card metadata is returned to the caller and excluded from the stored draft. A duplicate delivery reads the current metadata in the caller's scope.

**Verification at `70dd0e1`.** [G42](../qs-api/src/test/java/com/unify/querystudio/server/browser/GridCases.java) failed on both themes in `a1a9b1d`. After a successful server commit followed by an interrupted response, Retry now delivers the same command and reloading shows exactly one usable card. [C19](../qs-api/src/test/java/com/unify/querystudio/server/browser/ChoosingADatabaseCases.java) checks that switching waits for a pending source before asking whether to discard it. Passed 21 selected server checks, 263 native JavaScript tests, 18 TypeScript tests and 80 integrated checks. These include both themes, renaming a joined table and opening the saved alias again.

**Step 3 · SQL and working copies.** The server, HTTP and client failures in `464c3b6` drove the [working SQL parser](../qs-server/src/main/java/com/unify/querystudio/server/application/design/SqlService.java), [compiler input](../qs-server/src/main/java/com/unify/querystudio/server/application/design/DesignJson.java) and [typed responses](../qs-ui/src/frontend/designer.ts) in `da1b0fe`. The browser sends the complete working grid without card positions, field metadata or column formatting. Java collects populated cells, omits inactive options and maps compiler diagnostics to the original IDs. Parsing SQL allocates new IDs after the last issued number and binds criteria to them. Reload preserves the stored IDs. Java reports the sequence for subsequent edits even if the highest numbered column is removed. The legacy parse and compile routes still accept their previous payloads.

**Verification at `da1b0fe`.** On JDK 25, Docker and Chromium, 22 selected server checks, 264 native JavaScript tests, 19 TypeScript tests and 281 integrated checks passed. These cover all 71 grid cases per theme, 32 selected SQL and output cases per theme, the SQLite walkthroughs, switching and the four-row Seattle comparison. Both packaged File menu tests passed. They create a query, recover from a stale revision and an interrupted Save response, then reopen the query and check for a single version. Six additional PostgreSQL checks passed across both themes, covering the full demo walkthroughs, renaming a source and recovery from a lost addition response. Local reports are in `target/working-server.log`, `target/working-integrated.log`, `target/working-package.log` and `target/working-pg.log`.
