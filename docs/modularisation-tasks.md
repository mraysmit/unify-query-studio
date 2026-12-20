# Query Studio modularisation tasks

20 December 2026 · In progress · [Design](modularisation-design.md) · [Review findings](modularisation-review.md) · [Source ranges](modularisation-inventory.csv)

**Stage 4 in progress.** Both pages use one session per mount and the shared connection chooser. Project validation, query persistence and safe database registration precede the query and project workflows. The legacy controller still coordinates the unextracted surfaces.

The inventory assigns a primary task to each range. Later tasks can touch the same range. Existing production milestones P0–P5 still apply. Coordinate the switch protocol with P1 and access policy with P2.

## Delivery rules

* Work in small commits on `main`. For each change, establish a failing test for the intended behavior or boundary, record the failure, commit the test, implement the smallest fix and refactor while green. For existing behavior prove the characterization catches a deliberate local fault, then remove the fault. Keep mechanical moves and behavior changes independently reviewable.
* Use actual implementations, protocol fixtures, real JDBC and Playwright. Use a small hand-written clock, deferred answer or intent recorder for deterministic boundaries. Do not use Mockito or any replacement mocking framework.
* A temporary bridge can delegate to one implementation. Record its owner and removal task. Never dual-write a library, run a query twice, double-submit credentials or switch both controllers on at once.
* For each task record the baseline, failing test and observed failure, implementation revision, affected routes and targets, verification command and report, remaining risks and rollback. Extend the [behavior checklist](ui-concept-specification.md#behaviour-checklist) and [demo map](demo-coverage.md) before changing user-visible behavior.

## Implementation order

Follow the stages in order. Task numbers are stable references. The dependencies within each stage determine which work can proceed together.

| Stage | Work in delivery order | Exit evidence |
| --- | --- | --- |
| 1. Protect behavior and boundaries | M00 → M01 | A dead File action, omitted route, uncovered nested file and forbidden dependency each fail a test |
| 2. Share the designer and isolate services | M02 → M03 → M04 | Both routes run the same behaviors. Sessions work without a browser and use explicit adapters |
| 3. Prove presentation-only UI | M06 | The chooser follows supplied permissions and emits intents. Real switching works on both pages |
| 4. Integrate projects, persistence and switching | M05, M15 and M16 → M07 → M08 | Both downloaded copies reopen independently. Interrupted saves and failed multi-target opens preserve the previous workspace |
| 5. Complete the designer and server | M09 → M10 → M11 → M12 → M13 → M14, with M18 → M17 alongside | All controls follow supplied models. Execution, audit, cancellation and headings use explicit contracts. The tour preserves user state |
| 6. Qualify and remove bridges | M19 | Clean full build, coverage, rollback and manual evidence |

M08 owns the joint project and registration tests. M17 owns the headings integration. Once M11 and M18 both pass, retire the temporary parameter error decoder before closing stage 5. Keep structural extraction separate from changes to observable behavior.

## Baseline and shared path

### M00 · Capture observable behavior and the baseline

**Depends on** none · R1–R3 · [Browser suites](../qs-server/src/test/java/com/unify/querystudio/server/ui) and [Unify suites](../qs-server/src/test/java/com/unify/querystudio/server/unifyui)

- [x] Record test discovery by route, class, method, profile and target. Distinguish the default SQLite profile, PostgreSQL subclasses and tests creating personal targets.
- [x] Exercise File Save and Save As through the actual downloads. Save 42, edit to 73, save the project, save a copy with 95, close, reopen both and execute each query. Assert the versions and distinct results.
- [x] Reproduce the baseline and detect an omitted route, a dead action and a changed result. Assign F1–F8 to ProjectTest on both pages.

**Discovery baseline.** From `qs-server` run `mvn test "-Dtest=BrowserMatrixTest,ProjectTest" "-Dui.js-coverage=target/m00-confirm-coverage"` with Java 25 and Docker. [BrowserMatrixTest](../qs-server/src/test/java/com/unify/querystudio/server/BrowserMatrixTest.java) writes `target/browser-matrix.tsv`. Targets describe the fixture available to the test. Discovery includes inherited methods and does not prove execution. Compare execution separately with Surefire reports.

| Route | Default SQLite | OnPostgresql | TwoDatabases | Samples | Discovered |
| --- | ---: | ---: | ---: | ---: | ---: |
| `/` | 264 | 243 | 21 | 15 | 543 |
| `/unify.html` | 265 | 243 | 21 | 15 | 544 |

The extra Unify case covers branding. [R2](modularisation-review.md#r2--two-copies-maintain-a-single-behavior) records the 209 shared IDs and additional icon. Preserve the [26 walkthrough IDs and assignments](demo-coverage.md), [request examples](../qs-server/src/test/js/api.test.js) and [SQL fixtures](../qs-server/src/test/java/com/unify/querystudio/server/browser/GridSqlCases.java). The [F1 test](../qs-server/src/test/java/com/unify/querystudio/server/browser/ProjectCases.java) regenerates two v1 downloads in temporary storage, then reopens the bytes in a fresh browser context. [Workspace headers and restore requests](projects.md#server-storage-and-recovery) scope the imported versions.

**TDD evidence.** The assignment check failed on F1 in `23e6acd` and passed in `aabcd38`. Before recording `e546467`, local faults disconnected Save, substituted the original for the copy and changed 95 to 96. Chromium detected the missing download, wrong title and wrong result. All faults were removed. Omitting Unify failed the route assertion. The profile check in `dec7a19` exposed misclassified PostgreSQL cases, corrected in `0cb707a`.

**Combined verification.** Discovery after the browser tests tried to start another PostgreSQL fixture and failed. Revision `455b4db` isolates nested discovery from Quarkus listeners. The combined run passed all 16 project cases, the matrix check and 240 Node tests. Regenerate the baseline at that revision for comparison after M02. Keep the File regressions if the discovery tooling needs rollback.

### M01 · Make coverage and architecture checks trustworthy

**Depends on** M00 · R1 · [Coverage](../qs-server/src/test/js/browser-coverage.mjs) and [demo checks](../qs-server/src/test/js/demo-coverage.test.js)

- [x] Exercise nested, never-loaded and same-named files, missing theme entries, partial branches, Node file URLs, browser URLs, query strings and Windows paths.
- [x] Enumerate production scripts recursively from disk and map coverage by canonical relative path. Report execution of each browser entry separately from combined module coverage.
- [x] Bind coverage to the web build revision, reject stale results and compare actual route execution with M00. Replace the hard-coded scenario source pattern with a tested registry and explicit behavior assignments.
- [x] Add dependency tests for imports, re-exports, dynamic imports, cycles, browser globals and reverse Java dependencies. Seed failures with forbidden examples. Permit existing exceptions only at enumerated legacy paths with a removal task.
- [x] Moving a script or leaving it unused keeps it in the denominator. The forbidden transitive import fixture fails the check. Both existing page trees pass.

**TDD evidence.** Run `npm test` and the [full browser check](../README.md#building-and-testing) after changes. The original seven CLI cases failed in `a89a96d` and `71361f8` and passed in `74388ac` and `724581e`. The project-only run found 13 production scripts and correctly failed the full-coverage threshold.

| Failing check | Red | Green |
| --- | --- | --- |
| A same-length source edit or second capture reused old hits | `7caa225` | `3bda5e3` |
| Combined coverage hid an omitted method, wrong page or absent discovery report | `a345937` | `fc0a635` |
| Scenarios could only be checked by reading source text. Omitting Unify F1 failed the new method check | `da66d80` | `30ee3cf` |
| 25 forbidden import, cycle and global-access fixtures escaped detection | `dadfc54` | `01fdc1a` |
| Compiled references from application code to REST, JDBC and concrete infrastructure were accepted | `453ca4f` | `a8bf1f5` |

The [M00 assignments](../qs-server/src/test/resources/browser-baseline.tsv) record 303 method names across the original suites and inherited profiles. Add cases without dropping those obligations. Maven provisions the test parsers from `18e75ba` onward. Keep the reporter, capture writers and npm command together during rollback. Revert both registry changes together. Existing browser and server exceptions remain until their listed extraction tasks. Static checks cannot determine whether a component reimplemented a business decision, so keep the contradictory-input tests in M06, M12 and M13.

**Stage 1 verification on 20 December 2026.** A workspace build lost classes during the PostgreSQL grid suite. Discard that capture. The [full browser check](../README.md#building-and-testing) ran again in an isolated copy matching `a8bf1f5` after line-ending normalization. The run allowed one retry and reported no flakes, failures, errors or skips. Keep coverage with the checkout that produced it because V8 offsets depend on line endings.

| Check | Result |
| --- | --- |
| Access and Unify browser suites | 543 + 544 passed, including SQLite, PostgreSQL, both mixed-target profiles and all four demo suites |
| Discovery and compiled server boundaries | 4 passed |
| Node | 273 passed |
| Browser execution matched to discovery | 1,087 of 1,087 |
| Combined coverage | All 13 production scripts reached 100% of lines and measured code within lines |

These results qualify the pre-extraction baseline. M19 still requires the complete multi-module build and manual qualification.

### M02 · Share behavior before moving responsibilities

**Depends on** M01 · R2

- [x] **Fail first.** Assert both shell URLs load the same behavior module exactly once. Assert that the same behavior suite runs on both URLs and each current PostgreSQL profile.
- [x] Keep two tiny entries. Initially delegate both to one shared legacy controller with one set of API, model, text, view and tour modules. Convert duplicate Node tests to shared tests. Share the Java behavior cases while retaining explicit per-route runs, the correct API base URL, unique coverage filenames and Unify style tests.
- [x] **Done when** the six paired production scripts and four paired Node suites each have a single implementation, no copied feature logic remains and all M00 behavior cases still execute. Compare discovery by behavior and target. Retire temporary forwarding imports by M19.

**TDD evidence.** The baseline is `8c8c6ef`. The [entry checks](../qs-server/src/test/js/architecture.test.js) failed on the existing page logic and duplicate scripts in `2a5dd52`. Chromium saw zero shared controller loads on both routes with SQLite and PostgreSQL. In `3acba41` the same four checks saw one load each. The Node count changed from 273 to 161 after removing 114 repeated cases and adding two structural checks.

In `fa8b895`, [BrowserMatrixTest](../qs-server/src/test/java/com/unify/querystudio/server/BrowserMatrixTest.java) identified two different declaring classes for the same PostgreSQL canvas case. In `6967f12` each route inherited the same [browser cases](../qs-server/src/test/java/com/unify/querystudio/server/browser). The concrete classes select the route and fixture. Save conflicts use the server root for API calls. The targeted run passed four startup cases, four conflict cases, Unify branding, discovery and three server boundary checks.

**Full-run findings.** Discard the first capture. The shared TwoDatabases profile carried saved queries from Access into Unify. C17 assumed the last database was always the last focusable control and passed only on retry. A focused run of `89346be` reproduced the assumption on both routes with one and two saved queries respectively. In `41181aa`, [C17](../qs-server/src/test/java/com/unify/querystudio/server/browser/ChoosingADatabaseCases.java#L232) checks the saved query buttons in the tab order, then opens an empty project and verifies the original cycle.

The first report also matched only 1,086 executions. [UnifyStyleTest](../qs-server/src/test/java/com/unify/querystudio/server/unifyui/UnifyStyleTest.java) visited Access after Unify and Chromium retained only the Access scripts. In `452ab8f` the test takes a capture before navigating. Both entries were present in the focused rerun. The six focused checks passed without retries, including reopening the F1 downloads in a new context on both pages.

**Final verification on 20 December 2026.** The [full browser check](../README.md#building-and-testing) ran in a fresh copy of `452ab8f` with `-Dsurefire.rerunFailingTestsCount=0`. All 144 server source, test and build files matched the workspace. The discovery report was byte-identical to M01. Local reports are in `target/m02-final/qs-server/`.

| Report | Result |
| --- | --- |
| `matrix.log` | 543 Access and 544 Unify cases, discovery and three architecture tests passed. No failures, errors, skips or retries. All 161 Node tests passed. |
| `target/browser-matrix.tsv` | The same 1,087 route, profile, suite, method and target assignments as M01 |
| `coverage.log` | 1,087 of 1,087 browser cases matched their entry. All nine scripts reached 100% of lines and measured code within lines. |

**Migration and rollback.** M03 replaces the two forwarding imports with session wiring. M13 removes the remaining controller and M19 verifies bridge removal. For a full rollback revert the follow-up test changes, then the browser suite move and finally the module move. Keep each failing test with its implementation. No data or project migration is involved.

## First component and project lifecycle

### M03 · Introduce one session and command boundary

**Depends on** M02 · R3–R4

- [x] **Fail first.** Instantiate two sessions without a document object. Give both the same connection ID. Change one, deliver the other session's stale completion and assert independent state.
- [x] Define command payloads, display models, prompt IDs and final outcomes. Introduce one boot/dispose path, a transition owner for each state slice, operation tokens and an adapter for unmigrated actions. Track draft, edit, semantic and project revisions separately.
- [x] **Done when** a repeated response, a dismissal followed by an answer and a double click each cause at most one transition. Unmount/remount leaves one active listener set. The composition root contains wiring only.

**TDD evidence.** Session tests in `3ef52f6` failed on the missing owner and passed in `607b612`. Both routes lacked the boot entry in `995bdeb`. The `24cf4c1` run passed 165 Node tests and 19 Java checks including remounting, unsaved prompts, switching and File downloads. Run the [session tests](../qs-server/src/test/js/session.test.js) and C1, C11, C13, Q3 and F1. The temporary mount adapter is removed in M13. Revert the two pairs together for rollback.

### M04 · Extract HTTP and browser adapters

**Depends on** M03 · R6–R8

- [x] **Fail first.** Supply HTTP 200 HTML, malformed JSON, a rejected body read, empty 204, upload 202, conflict 409 and a 422 containing a usable design. Assert typed outcomes and preservation of diagnostics. Feed malformed preferences and disabled IndexedDB at startup.
- [x] Move paths, encoding, request headers, response validation and error decoding into the transport adapter. Bind workspace and expected reconnect ID to the operation. Split preferences, parameter recall, recent files, project snapshots, file input, clipboard, download, ID and timer ports. Preserve native user gestures.
- [x] **Done when** no renderer calls these services, passwords do not enter snapshots or logs, browser storage failure does not block a download and account changes cannot inherit another user's inputs. Verify cleanup of temporary URLs and timers.

**TDD evidence.** In `478ee38` all ten transport scenarios failed and the storage adapters were absent. The `e5204ef` run passed 178 Node tests and 57 Java checks including both routes' configured and personal targets, project downloads, reconnects and parameter recall. Parameter values stay in memory. Revert the service wiring with the adapter move. The remaining controller calls the ports until the corresponding workflow extractions.

### M05 · Establish the project and layout codecs

**Depends on** M06 · R6–R7 · [Current format implementation](../qs-server/src/main/resources/META-INF/resources/js/projects/v1.js)

- [x] **Fail first.** Use [Northstar](../samples/Northstar.qstudio) and a real downloaded project. Try missing references, extra nested fields, bad coordinates, duplicate IDs, a missing target, broken version order, an unsupported format and a version exceeding the restore request limit. Assert zero remote calls and cache writes for invalid input.
- [x] Extract pure read/write functions for project v1 and persisted layout. Document accepted optional fields. Construct allowed values explicitly. Preserve logical IDs, saved-query SQL, history order, declared parameter types, SQL view, headings behavior and column properties. Do not infer file identity from a filename.
- [x] **Done when** valid existing files round-trip by meaning in Node, a normalized file satisfies the actual restore contract and no secrets, raw parameter values, database bytes or runtime handles appear.

**TDD evidence.** The `2a0982e` tests exposed partial restore and nested data leakage. The codecs in `3216e54` passed 184 Node tests. All 16 project cases passed in the M15 test run, including recovery from a damaged copy with no requests or recent-file changes followed by three successful version restores. [Version 1 validation](projects.md#version-1-validation) applies before restore and when exporting. Roll back the reader and writer as a pair without editing saved files.

### M06 · Deliver a presentation-only connection chooser

**Depends on** M03–M04 · R4–R5 and R7 · First end-to-end component

- [x] **Fail first.** Render fixed rows with deliberately conflicting IDs and enabled flags. Verify the component follows its input, emits only the selected key and cannot access fetch or storage. Hold catalog and library requests, cancel, start another visit and release the old requests last.
- [x] Move policy, sample exclusion, ten-entry recent order, allowed types, expected identity, upload sequencing, forget and connection selection into projections and workflows. Use one path for startup, File, title, reconnect and recent items. Separate open, clear history, forget and cancel commands.
- [x] **Done when** both themes pass Connecting, ChoosingADatabase, NewConnection and applicable demo tests. No sample shortcuts appear on startup. A wrong SQLite file stays in the reconnect dialog and creates no entry. The original design survives failed reads. Track staged registration separately under M16.

**TDD evidence.** The [chooser tests](../qs-server/src/test/js/connections.test.js) in `64c02e0` required independent mounts, supplied permissions, cancellation and bounded uploads. In `0fba5b9` 182 Node tests and all 145 targeted Java checks passed. The Java run included both pages on SQLite and PostgreSQL, the mixed-target chooser, file and project operations and demo isolation with retries disabled. Registration ordering remains unchanged until M16. Revert the row and form mounts with their controller wiring.

### M07 · Extract query and history commands

**Depends on** M05, M06, M15, M16 · R3–R4

- [x] **Fail first.** Hold a save and edit again. Deliver a late create after another document opens. Reject a conflict-copy create. Resolve two versions in reverse order. In each case verify identity, name, latest base, dirty state, visible SQL and stored versions.
- [x] Drop the response after a committed create. Retry the same operation and verify one query and version, even with an unrelated same-name query. Keep an unknown outcome pending until reconciled.
- [x] Bind New, Save, Save as copy, rename, delete, open and history to one library workflow. Capture inputs before awaiting. Use a narrow SQL synchronization interface until M10. Never treat a failed list as proof that a library is empty.
- [x] **Done when** File, quick actions, ribbon, context menu and shortcuts use the same eligibility and outcomes. Preserve mode-specific choices, actionable blank-query recovery, explicit overwrite conflict handling and Q1–Q15.

**TDD evidence.** The browser dropped a real committed create response in `239cdc8`. The client in `fa4fa9b` reconciles by write ID and checks ownership and edit revisions before applying results. All 165 targeted Java checks passed across both themes, including PostgreSQL saves and Q1–Q15. All 190 Node tests passed. Keep receipt support on the server during a client rollback.

### M08 · Extract project orchestration and safe replacement

**Depends on** M05–M07, M15, M16 · R3–R6

- [x] **Fail first.** Cancel at naming, unsaved SQL, query save, project save, reconnect and catalog load. Fail the second connection and an intermediate imported version. Interrupt download handoff and workspace cleanup separately. Keep a committed save and retain unsaved work for failed replacements.
- [x] Build one staged project workflow for create, open, copy, save, recent and close. Allow only the current candidate to commit. Retire callback chains. Distinguish a browser copy, a requested download and an observed failure. Clean up only the candidate on rollback.
- [x] With storage disabled, request a download and cancel at the browser. A request alone cannot authorize closing or deleting the only working copy. Require explicit confirmation or discard before release. Change an already captured query during export. Verify the complete library revision before accepting the snapshot or retry the capture.
- [ ] **Done when** the real picker and actual downloaded bytes work in a fresh browser context after server working data is removed. Also restart a disposable server and reopen, reattaching SQLite and re-entering PostgreSQL credentials. Run dependent queries, switch targets, restore history and verify options. Repeat with storage disabled. Fail the last restore and verify no staged target or workspace was published.

**TDD evidence.** `8e0deae` and `d559ee3` exposed partial snapshot acceptance and unsafe close on both pages. `9b34af3` passed all 25 targeted Java checks and 196 Node tests. A separate Java process replayed Sales, Forecast, Inventory and Shop.db on both pages from the first run's files using QS_RECOVERY_CAPTURE then QS_RECOVERY_REPLAY. PostgreSQL reconnection was tested after explicit removal. Repeat with a stable PostgreSQL address across processes for the final qualification.

## Editor and presentation

### M09 · Make editor transitions the only document writers

**Depends on** M03, M05, M08 · R7

- [x] **Fail first.** Exercise join type, visibility, sort, totals, crosstab, unique flags, field alias, criteria, column width, card position, format and name changes using frozen inputs. Check which changes require compilation, re-rendering, a dirty flag or result invalidation.
- [x] Move mutations from event handlers into editor operations. Separate grid navigation and selection, persisted layout, Access input conventions, type categories and wire conversion. Give each editor a deterministic ID source.
- [x] **Done when** an edit trace replays without a browser, column IDs still address the correct criteria after a round trip, metadata edits do not trigger unnecessary compilation and UI code cannot mutate the live query.

**TDD evidence.** `431d33d` required a deterministic replay on frozen input. `8e4397b` passed 198 Node tests and all 232 Java checks in ProjectTest, CanvasTest, GridTest and GridSqlTest on both themes without retries. Roll back the module split and consumers together.

### M10 · Own SQL synchronization in one workflow

**Depends on** M04, M07, M09 · R4 and R7

- [ ] **Fail first.** Use a controlled clock around the 120 ms debounce. Deliver old responses during the delay, during hydration, after switching and after closing. Blur directly into Save and Run. Return 422 with a design, SQL-only success and a failed fields call.
- [ ] Extract parse, apply, hydrate, compile and import/export. Use revision-aware outcomes for explicit Apply and live typing. Serialize source additions and verify the owner again after every await. Replace the M07 bridge.
- [ ] **Done when** only matching answers update SQL or diagnostics. Invalid drafts survive, SQL view reopens as saved, target SQL is copied or exported, canonical SQL is saved, and Java still owns SQL semantics.

### M11 · Separate preview from the datasheet

**Depends on** M04, M10 · R4, R8

- [ ] **Fail first.** Change the design during a run, cancel before completion, leave a table tab, retry an invalid parameter and switch accounts with the same parameter name. Include qualified names containing dots and quotes.
- [ ] Move prompts, conversion intent, preview limits, run ID, retries and cancellation to the workflow. Store typed rows and identifier arrays. Localize legacy error decoding in the adapter pending M18. Keep formatting, focus and transient widths in presentation.
- [ ] **Done when** stale rows cannot appear under another query, the active view never changes on a late reply, cancellation remains owner-restricted and table and query previews use bounded server execution.

### M12 · Extract shell, dialogs, menus and command surfaces

**Depends on** M06–M08, M10–M11 · R2–R3

- [ ] **Fail first.** Render File and the ribbon from one capability snapshot. Assert precise command payloads for standalone versus project Ctrl+S, a direct design shortcut versus New query, disabled entries and Escape. Test keyboard-only navigation at narrow and desktop widths.
- [ ] Extract the dialog host, title, ribbon, File, menus and shell. Share markup and structural CSS where semantics match. Retain theme tokens, icons, labels, landmarks, native controls and intentional branded differences. Remove programmatic clicks used to invoke business logic.
- [ ] **Done when** components accept frozen display models, emit data-only intents, restore focus, support keyboard navigation and cannot call application services. Retain layout and Unify-specific browser assertions.

### M13 · Extract editor surfaces and remove the legacy controller

**Depends on** M09–M12 · R4, R7–R8

- [ ] **Fail first.** Mount each surface independently with an intent recorder. Check dragging, grid edits, keyboard selection, native undo, focus after redraw, property changes, builder choices, result resizing and SQL diagnostics. Reject state mutation and direct requests.
- [ ] Apply M06's contradictory-input test to every component, including M12. Supply an existing query with Save disabled and numeric fields with restricted totals. Verify supplied choices, enabled states and emitted intents without recomputing policy.
- [ ] Move navigation and tabs, then canvas, grid, inspector, SQL editor and results in separately reversible changes. For each, move policy into selectors before moving DOM code. Keep transient drag geometry private. Emit one committed layout edit. Replace rendered HTML caches with data.
- [ ] **Done when** the remaining controller holds no designer state, UI components depend only on display contracts and helpers, and the canvas, grid, menu, keyboard, layout, output and saving matrix still passes. Move the final tour bridge in M14.

### M14 · Isolate the guided demo

**Depends on** M08, M13 · R8

- [ ] **Fail first.** Start from an unsaved project with a pending query, preview and private connection. Stop during a create, make cleanup fail, deny the sample and take the original catalog offline. Compare application data and restored visual state independently.
- [ ] Put control driving, scenario metadata, panel presentation and session ownership in separate modules. Keep real interactions and the public demo façade. Reject personal submissions and preference changes in the tour. Wait for known writes and remove only owned IDs.
- [ ] **Done when** all 26 baseline scenarios and safety cases pass on both pages and applicable profiles, including the database switch. Report any cleanup failure. Prove that a same-named user query survives.

## Server boundaries

### M15 · Separate request scope from query persistence

**Depends on** M06 · R6, R9

- [x] **Fail first.** Exercise the same logical ID across two owners, two workspaces and the standalone library. Include malformed headers, partial restore, close, revocation, stale base, saved-source expansion and direct saved-version runs.
- [x] Parse request context at the HTTP edge. Introduce application records and explicit scoped repository calls, including lazy catalog loads. Remove resource types, HTTP exceptions and Vert.x references from JDBC code. Preserve physical keys, owner predicates and locks. Document policy for revoked history before changing it.
- [x] Establish an owner- and workspace-scoped write identifier and outcome lookup for M07, and a library revision for M08. Test retries after commit and concurrent changes. Keep existing clients compatible and use additive migrations if needed.
- [x] **Done when** the repository can be called without a request against real PostgreSQL, existing V1–V6 installations can upgrade without data loss, cleanup cannot touch another scope and existing API results remain compatible.

**TDD evidence.** The red run in `e438b74` returned 404 for library revisions, accepted a shortened workspace ID and exposed REST and Vert.x imports in JDBC. The `02f4c98` run passed 55 Java checks and 184 Node tests including direct repository calls, scope isolation and replay. Keep V7 in place on rollback. Verify a populated upgrade separately.

**TDD evidence.** The populated upgrade in `f0b7949` passed with V7 applied to existing rows. The combined M08 run passed all 25 Java checks.

### M16 · Separate target policy, registration and pool management

**Depends on** M06 · R5, R9

- [x] **Fail first.** Verify current role, allowlist, stable identity and cleanup rules. In a separate P1 test assert no upload before consent to leave dirty work, no publication on cancel, retry after a lost response and cleanup of expired or interrupted attempts.
- [x] Reconcile C21 explicitly. The current [C21 case](../qs-server/src/test/java/com/unify/querystudio/server/browser/NewConnectionCases.java#L136) expects the personal PostgreSQL entry to exist after cancelling the unsaved-work dialog. Preserve that test for extraction. In the separate protocol change, update both route expectations and the checklist to require no entry after cancellation. Keep the original design and cleared password assertions.
- [x] Break the registry/pool cycle. Move identity and HTTP translation to adapters. Keep validation and a bounded, owner-scoped registration lifecycle in the application. Agree the additive P1 staging contract before changing requests. Keep old clients compatible through rollout.
- [x] Prepare all personal targets for one project under one owner-bound attempt. Permit catalog and restore checks against those private targets. Commit the entire set and workspace together. Test abort, expiry and lost acknowledgement without replacing any live pool on failure.
- [x] **Done when** real SQLite and PostgreSQL tests cover wrong targets, registration races, pool replacement, interruption and cleanup. Verify 64 MiB uploads, 192 KiB chunks, 256 KiB HTTP requests, and that cancelled switches leave the prior target usable.

**TDD evidence.** Both C21 runs in `46a1dd0` recorded a credentials POST before consent. A private candidate returned 200 outside its attempt. In `6662aa2` the integrated run passed 44 Java and 185 Node tests including expiry, consent and replacement. Retain compatibility endpoints during rollback. Verify the full transfer limits and interruption cases separately.

**TDD evidence.** The M08 run passed all eight personal-connection checks. The 64 MiB test transfers every byte in 192 KiB or smaller requests, runs a query, and deletes the target. The separate request-limit test checks a 413 response using HTTP Expect Continue before sending an oversized body.

### M17 · Extract design and catalog application services

**Depends on** M15, M16, M18 · R9

- [ ] **Fail first.** Assert status, diagnostics, cell ranges, revision echo, timing header, lazy fields, drift and alias behavior at the HTTP edge. Use golden SQL and real dialect fixtures for semantic comparisons.
- [ ] Move coordination out of catalog, functions, SQL and design resources. Keep DTO mapping at the edge. Preserve recoverable 422 designs, saved-query visibility, heading reads and Calcite's authority. Use the M18 execution boundary for headings.
- [ ] **Done when** contract tests pass with unchanged public payloads, both dialects preserve query meaning and the existing warm median checks remain below 200 ms, including the 1,000-table fixture. Record end-to-end interaction timing separately.

### M18 · Extract preview execution, cancellation and audit

**Depends on** M08, M15, M16 · R8–R9

- [ ] **Fail first.** Cover denied, malformed, duplicate ID, invalid parameter, cancellation, timeout, database failure, truncation and success. Assert required audit outcomes and cleanup for query, table and crosstab paths.
- [ ] Move run coordination to an application service. Retain different heading and preview policies, owner-only cancellation and compile-before-run. Introduce a compatible structured parameter error and remove the browser wording dependency after both sides support it.
- [ ] **Done when** real driver, registry, audit and owner tests prove bounded reads, released resources and stable error responses. Verify the headings policy uses the same authorization boundary with its own audit action.

## Completion criteria

### M19 · Remove bridges and qualify both pages

**Depends on** M00–M18

- [ ] No duplicate designer logic, legacy exceptions, reverse imports, cyclic dependencies or shadow implementations. Inspect direct and indirect dependencies. Confirm no component receives a mutable domain object, database client or catch-all service bag.
- [ ] Reconcile the original source inventory against final owners and record removals. Cross-reference updated project, technical, UI, demo and operational documentation. Keep the old inventory and its line numbers as the baseline.
- [ ] Run the following from a clean disposable checkout with Java 25, Node and Docker. Run one Quarkus test process at a time. Require successful Java and Node tests and 100% line and within-line JavaScript coverage of the expected production modules. Check per-route execution against M00.

```sh
mvn install "-Dui.js-coverage=target/js-coverage"
cd qs-server
npm run browser-coverage
```

- [ ] Complete the [P1 Seattle journey](production-implementation-plan.md#switch-and-upload-contract) on both targets, plus the separate two-customer sample project. Save, restart, recover, switch, cancel, reopen both copies and compare values, versions and layouts. Record keyboard, focus, contrast and responsive evidence on both themes.
- [ ] Restore the prior entry wiring in a disposable build and reopen a v1 project. Revert a failing extraction as a unit. Do not roll back working data or rewrite applied migrations. If an additive protocol has shipped, retain old-client compatibility until rollout closes.
- [ ] Report remaining access, retention and operational risks against P2–P5. Passing this phase means the architectural boundary works. Production release still requires the separate rollout decision.
