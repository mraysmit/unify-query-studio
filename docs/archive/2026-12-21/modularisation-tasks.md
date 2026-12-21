# Query Studio modularisation tasks

20 December 2026 · Implementation verified · [Design](modularisation-design.md) · [Review findings](modularisation-review.md) · [Source ranges](../../modularisation-inventory.csv)

**Historical scope.** This records M00–M19. The [production implementation plan](production-implementation-plan.md#implementation-order) now governs module boundaries and the transfer of browser workflows into Java. Use the [current build instructions](../../../README.md#building-and-testing) for the split artifacts.

**Stages 1–6 complete.** Both entries now mount a shared workspace and presentation components. The server has separate HTTP, application and infrastructure packages. See the [qualification evidence](#qualification-evidence) and the remaining P2–P5 release decisions. The [inventory](../../modularisation-inventory.csv) pairs all 383 original ranges with their final owners.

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

**Depends on** none · R1–R3 · [Browser suites](../../../qs-api/src/test/java/com/unify/querystudio/server/ui) and [Unify suites](../../../qs-api/src/test/java/com/unify/querystudio/server/unifyui)

- [x] Record test discovery by route, class, method, profile and target. Distinguish the default SQLite profile, PostgreSQL subclasses and tests creating personal targets.
- [x] Exercise File Save and Save As through the actual downloads. Save 42, edit to 73, save the project, save a copy with 95, close, reopen both and execute each query. Assert the versions and distinct results.
- [x] Reproduce the baseline and detect an omitted route, a dead action and a changed result. Assign F1–F8 to ProjectTest on both pages.

**Discovery baseline.** From `qs-server` run `mvn test "-Dtest=BrowserMatrixTest,ProjectTest" "-Dui.js-coverage=target/m00-confirm-coverage"` with Java 25 and Docker. [BrowserMatrixTest](../../../qs-api/src/test/java/com/unify/querystudio/server/BrowserMatrixTest.java) writes `target/browser-matrix.tsv`. Targets describe the fixture available to the test. Discovery includes inherited methods and does not prove execution. Compare execution separately with Surefire reports.

| Route | Default SQLite | OnPostgresql | TwoDatabases | Samples | Discovered |
| --- | ---: | ---: | ---: | ---: | ---: |
| `/` | 264 | 243 | 21 | 15 | 543 |
| `/unify.html` | 265 | 243 | 21 | 15 | 544 |

The extra Unify case covers branding. [R2](modularisation-review.md#r2--two-copies-maintain-a-single-behavior) records the 209 shared IDs and additional icon. Preserve the [26 walkthrough IDs and assignments](demo-coverage.md), [request examples](../../../qs-ui/src/test/js/api.test.js) and [SQL fixtures](../../../qs-api/src/test/java/com/unify/querystudio/server/browser/GridSqlCases.java). The [F1 test](../../../qs-api/src/test/java/com/unify/querystudio/server/browser/ProjectCases.java) regenerates two v1 downloads in temporary storage, then reopens the bytes in a fresh browser context. [Workspace headers and restore requests](projects.md#server-storage-and-recovery) scope the imported versions.

**TDD evidence.** The assignment check failed on F1 in `23e6acd` and passed in `aabcd38`. Before recording `e546467`, local faults disconnected Save, substituted the original for the copy and changed 95 to 96. Chromium detected the missing download, wrong title and wrong result. All faults were removed. Omitting Unify failed the route assertion. The profile check in `dec7a19` exposed misclassified PostgreSQL cases, corrected in `0cb707a`.

**Combined verification.** Discovery after the browser tests tried to start another PostgreSQL fixture and failed. Revision `455b4db` isolates nested discovery from Quarkus listeners. The combined run passed all 16 project cases, the matrix check and 240 Node tests. Regenerate the baseline at that revision for comparison after M02. Keep the File regressions if the discovery tooling needs rollback.

### M01 · Make coverage and architecture checks trustworthy

**Depends on** M00 · R1 · [Coverage](../../../qs-ui/src/test/js/browser-coverage.mjs) and [demo checks](../../../qs-ui/src/test/js/demo-coverage.test.js)

- [x] Exercise nested, never-loaded and same-named files, missing theme entries, partial branches, Node file URLs, browser URLs, query strings and Windows paths.
- [x] Enumerate production scripts recursively from disk and map coverage by canonical relative path. Report execution of each browser entry separately from combined module coverage.
- [x] Bind coverage to the web build revision, reject stale results and compare actual route execution with M00. Replace the hard-coded scenario source pattern with a tested registry and explicit behavior assignments.
- [x] Add dependency tests for imports, re-exports, dynamic imports, cycles, browser globals and reverse Java dependencies. Seed failures with forbidden examples. Permit existing exceptions only at enumerated legacy paths with a removal task.
- [x] Moving a script or leaving it unused keeps it in the denominator. The forbidden transitive import fixture fails the check. Both existing page trees pass.

**TDD evidence.** Run `npm test` and the [full browser check](../../../README.md#building-and-testing) after changes. The original seven CLI cases failed in `a89a96d` and `71361f8` and passed in `74388ac` and `724581e`. The project-only run found 13 production scripts and correctly failed the full-coverage threshold.

| Failing check | Red | Green |
| --- | --- | --- |
| A same-length source edit or second capture reused old hits | `7caa225` | `3bda5e3` |
| Combined coverage hid an omitted method, wrong page or absent discovery report | `a345937` | `fc0a635` |
| Scenarios could only be checked by reading source text. Omitting Unify F1 failed the new method check | `da66d80` | `30ee3cf` |
| 25 forbidden import, cycle and global-access fixtures escaped detection | `dadfc54` | `01fdc1a` |
| Compiled references from application code to REST, JDBC and concrete infrastructure were accepted | `453ca4f` | `a8bf1f5` |

The [M00 assignments](../../../qs-api/src/test/resources/browser-baseline.tsv) record 303 method names across the original suites and inherited profiles. Add cases without dropping those obligations. Maven provisions the test parsers from `18e75ba` onward. Keep the reporter, capture writers and npm command together during rollback. Revert both registry changes together. Existing browser and server exceptions remain until their listed extraction tasks. Static checks cannot determine whether a component reimplemented a business decision, so keep the contradictory-input tests in M06, M12 and M13.

**Stage 1 verification on 20 December 2026.** A workspace build lost classes during the PostgreSQL grid suite. Discard that capture. The [full browser check](../../../README.md#building-and-testing) ran again in an isolated copy matching `a8bf1f5` after line-ending normalization. The run allowed one retry and reported no flakes, failures, errors or skips. Keep coverage with the checkout that produced it because V8 offsets depend on line endings.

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

**TDD evidence.** The baseline is `8c8c6ef`. The [entry checks](../../../qs-ui/src/test/js/architecture.test.js) failed on the existing page logic and duplicate scripts in `2a5dd52`. Chromium saw zero shared controller loads on both routes with SQLite and PostgreSQL. In `3acba41` the same four checks saw one load each. The Node count changed from 273 to 161 after removing 114 repeated cases and adding two structural checks.

In `fa8b895`, [BrowserMatrixTest](../../../qs-api/src/test/java/com/unify/querystudio/server/BrowserMatrixTest.java) identified two different declaring classes for the same PostgreSQL canvas case. In `6967f12` each route inherited the same [browser cases](../../../qs-api/src/test/java/com/unify/querystudio/server/browser). The concrete classes select the route and fixture. Save conflicts use the server root for API calls. The targeted run passed four startup cases, four conflict cases, Unify branding, discovery and three server boundary checks.

**Full-run findings.** Discard the first capture. The shared TwoDatabases profile carried saved queries from Access into Unify. C17 assumed the last database was always the last focusable control and passed only on retry. A focused run of `89346be` reproduced the assumption on both routes with one and two saved queries respectively. In `41181aa`, [C17](../../../qs-api/src/test/java/com/unify/querystudio/server/browser/ChoosingADatabaseCases.java#L232) checks the saved query buttons in the tab order, then opens an empty project and verifies the original cycle.

The first report also matched only 1,086 executions. [UnifyStyleTest](../../../qs-api/src/test/java/com/unify/querystudio/server/unifyui/UnifyStyleTest.java) visited Access after Unify and Chromium retained only the Access scripts. In `452ab8f` the test takes a capture before navigating. Both entries were present in the focused rerun. The six focused checks passed without retries, including reopening the F1 downloads in a new context on both pages.

**Final verification on 20 December 2026.** The [full browser check](../../../README.md#building-and-testing) ran in a fresh copy of `452ab8f` with `-Dsurefire.rerunFailingTestsCount=0`. All 144 server source, test and build files matched the workspace. The discovery report was byte-identical to M01. Local reports are in `target/m02-final/qs-server/`.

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

**TDD evidence.** Session tests in `3ef52f6` failed on the missing owner and passed in `607b612`. Both routes lacked the boot entry in `995bdeb`. The `24cf4c1` run passed 165 Node tests and 19 Java checks including remounting, unsaved prompts, switching and File downloads. Run the [session tests](../../../qs-ui/src/test/js/session.test.js) and C1, C11, C13, Q3 and F1. The temporary mount adapter is removed in M13. Revert the two pairs together for rollback.

### M04 · Extract HTTP and browser adapters

**Depends on** M03 · R6–R8

- [x] **Fail first.** Supply HTTP 200 HTML, malformed JSON, a rejected body read, empty 204, upload 202, conflict 409 and a 422 containing a usable design. Assert typed outcomes and preservation of diagnostics. Feed malformed preferences and disabled IndexedDB at startup.
- [x] Move paths, encoding, request headers, response validation and error decoding into the transport adapter. Bind workspace and expected reconnect ID to the operation. Split preferences, parameter recall, recent files, project snapshots, file input, clipboard, download, ID and timer ports. Preserve native user gestures.
- [x] **Done when** no renderer calls these services, passwords do not enter snapshots or logs, browser storage failure does not block a download and account changes cannot inherit another user's inputs. Verify cleanup of temporary URLs and timers.

**TDD evidence.** In `478ee38` all ten transport scenarios failed and the storage adapters were absent. The `e5204ef` run passed 178 Node tests and 57 Java checks including both routes' configured and personal targets, project downloads, reconnects and parameter recall. Parameter values stay in memory. Revert the service wiring with the adapter move. The remaining controller calls the ports until the corresponding workflow extractions.

### M05 · Establish the project and layout codecs

**Depends on** M06 · R6–R7 · [Current format implementation](../../../qs-ui/src/main/resources/META-INF/resources/js/projects/v1.js)

- [x] **Fail first.** Use [Northstar](../../../samples/Northstar.qstudio) and a real downloaded project. Try missing references, extra nested fields, bad coordinates, duplicate IDs, a missing target, broken version order, an unsupported format and a version exceeding the restore request limit. Assert zero remote calls and cache writes for invalid input.
- [x] Extract pure read/write functions for project v1 and persisted layout. Document accepted optional fields. Construct allowed values explicitly. Preserve logical IDs, saved-query SQL, history order, declared parameter types, SQL view, headings behavior and column properties. Do not infer file identity from a filename.
- [x] **Done when** valid existing files round-trip by meaning in Node, a normalized file satisfies the actual restore contract and no secrets, raw parameter values, database bytes or runtime handles appear.

**TDD evidence.** The `2a0982e` tests exposed partial restore and nested data leakage. The codecs in `3216e54` passed 184 Node tests. All 16 project cases passed in the M15 test run, including recovery from a damaged copy with no requests or recent-file changes followed by three successful version restores. [Version 1 validation](projects.md#version-1-validation) applies before restore and when exporting. Roll back the reader and writer as a pair without editing saved files.

### M06 · Deliver a presentation-only connection chooser

**Depends on** M03–M04 · R4–R5 and R7 · First end-to-end component

- [x] **Fail first.** Render fixed rows with deliberately conflicting IDs and enabled flags. Verify the component follows its input, emits only the selected key and cannot access fetch or storage. Hold catalog and library requests, cancel, start another visit and release the old requests last.
- [x] Move policy, sample exclusion, ten-entry recent order, allowed types, expected identity, upload sequencing, forget and connection selection into projections and workflows. Use one path for startup, File, title, reconnect and recent items. Separate open, clear history, forget and cancel commands.
- [x] **Done when** both themes pass Connecting, ChoosingADatabase, NewConnection and applicable demo tests. No sample shortcuts appear on startup. A wrong SQLite file stays in the reconnect dialog and creates no entry. The original design survives failed reads. Track staged registration separately under M16.

**TDD evidence.** The [chooser tests](../../../qs-ui/src/test/js/connections.test.js) in `64c02e0` required independent mounts, supplied permissions, cancellation and bounded uploads. In `0fba5b9` 182 Node tests and all 145 targeted Java checks passed. The Java run included both pages on SQLite and PostgreSQL, the mixed-target chooser, file and project operations and demo isolation with retries disabled. Registration ordering remains unchanged until M16. Revert the row and form mounts with their controller wiring.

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
- [x] **Done when** the real picker and actual downloaded bytes work in a fresh browser context after server working data is removed. Also restart a disposable server and reopen, reattaching SQLite and re-entering PostgreSQL credentials. Run dependent queries, switch targets, restore history and verify options. Repeat with storage disabled. Fail the last restore and verify no staged target or workspace was published.

**TDD evidence.** `8e0deae` and `d559ee3` exposed partial snapshot acceptance and unsafe close on both pages. `9b34af3` passed all 25 targeted Java checks and 196 Node tests. A separate Java process replayed Sales, Forecast, Inventory and Shop.db on both pages from the first run's files using QS_RECOVERY_CAPTURE then QS_RECOVERY_REPLAY. The final restart rehearsal below covers PostgreSQL at the same address across two processes.

## Editor and presentation

### M09 · Make editor transitions the only document writers

**Depends on** M03, M05, M08 · R7

- [x] **Fail first.** Exercise join type, visibility, sort, totals, crosstab, unique flags, field alias, criteria, column width, card position, format and name changes using frozen inputs. Check which changes require compilation, re-rendering, a dirty flag or result invalidation.
- [x] Move mutations from event handlers into editor operations. Separate grid navigation and selection, persisted layout, Access input conventions, type categories and wire conversion. Give each editor a deterministic ID source.
- [x] **Done when** an edit trace replays without a browser, column IDs still address the correct criteria after a round trip, metadata edits do not trigger unnecessary compilation and UI code cannot mutate the live query.

**TDD evidence.** `431d33d` required a deterministic replay on frozen input. `8e4397b` passed 198 Node tests and all 232 Java checks in ProjectTest, CanvasTest, GridTest and GridSqlTest on both themes without retries. Roll back the module split and consumers together.

### M10 · Own SQL synchronization in one workflow

**Depends on** M04, M07, M09 · R4 and R7

- [x] **Fail first.** Use a controlled clock around the 120 ms debounce. Deliver old responses during the delay, during hydration, after switching and after closing. Blur directly into Save and Run. Return 422 with a design, SQL-only success and a failed fields call.
- [x] Extract parse, apply, hydrate, compile and import/export. Use revision-aware outcomes for explicit Apply and live typing. Serialize source additions and verify the owner again after every await. Replace the M07 bridge.
- [x] **Done when** only matching answers update SQL or diagnostics. Invalid drafts survive, SQL view reopens as saved, target SQL is copied or exported, canonical SQL is saved, and Java still owns SQL semantics.

**TDD evidence.** `49100fe` and `35990f7` isolated SQL timing and ownership. `0b908b2` moved parsing and compilation. The two S2 failures in `target/m11-preview/matrix.log` exposed the missing wildcard when a fields request fails. `9516d74` reproduced that gap before `cd15ad6` fixed it. All eight S2 cases passed in `target/m18-red/matrix.log`. Revert the workflow together with the workspace calls.

### M11 · Separate preview from the datasheet

**Depends on** M04, M10 · R4, R8

- [x] **Fail first.** Change the design during a run, cancel before completion, leave a table tab, retry an invalid parameter and switch accounts with the same parameter name. Include qualified names containing dots and quotes.
- [x] Move prompts, conversion intent, preview limits, run ID, retries and cancellation to the workflow. Store typed rows and identifier arrays. Localize legacy error decoding in the adapter pending M18. Keep formatting, focus and transient widths in presentation.
- [x] **Done when** stale rows cannot appear under another query, the active view never changes on a late reply, cancellation remains owner-restricted and table and query previews use bounded server execution.

**TDD evidence.** `e1beffb` required cancellation, stale-answer suppression and unambiguous table keys before `f6b7139` extracted the preview workflow. `816982f` then required a structured parameter identifier. `e500fa0` removed the temporary message parser after the server update. Both R13 suites passed in `target/m14-bind/matrix.log`. Keep the additive response field when rolling back the client.

### M12 · Extract shell, dialogs, menus and command surfaces

**Depends on** M06–M08, M10–M11 · R2–R3

- [x] **Fail first.** Render File and the ribbon from one capability snapshot. Assert precise command payloads for standalone versus project Ctrl+S, a direct design shortcut versus New query, disabled entries and Escape. Test keyboard-only navigation at narrow and desktop widths.
- [x] Extract the dialog host, title, ribbon, File, menus and shell. Share markup and structural CSS where semantics match. Retain theme tokens, icons, labels, landmarks, native controls and intentional branded differences. Remove programmatic clicks used to invoke business logic.
- [x] **Done when** components accept frozen display models, emit data-only intents, restore focus, support keyboard navigation and cannot call application services. Retain layout and Unify-specific browser assertions.

**TDD evidence.** `f9d5487` introduced command and surface tests before `bd01d40`. `381ad0a` then required a single File Save intent for an empty design or unfinished SQL. `9a443db` supplies the corresponding recovery view. Both Menu suites, project workflows and Q1 saves passed in `target/m14-bind/matrix.log`. `88420af` rejected duplicated inline style sheets and `d22338a` extracted common rules with 75 theme variables. Roll back shell, command projection, styles and bindings together.

### M13 · Extract editor surfaces and remove the legacy controller

**Depends on** M09–M12 · R4, R7–R8

- [x] **Fail first.** Mount each surface independently with an intent recorder. Check dragging, grid edits, keyboard selection, native undo, focus after redraw, property changes, builder choices, result resizing and SQL diagnostics. Reject state mutation and direct requests.
- [x] Apply M06's contradictory-input test to every component, including M12. Supply an existing query with Save disabled and numeric fields with restricted totals. Verify supplied choices, enabled states and emitted intents without recomputing policy.
- [x] Move navigation and tabs, then canvas, grid, inspector, SQL editor and results in separately reversible changes. For each, move policy into selectors before moving DOM code. Keep transient drag geometry private. Emit one committed layout edit. Replace rendered HTML caches with data.
- [x] **Done when** the remaining controller holds no designer state, UI components depend only on display contracts and helpers, and the canvas, grid, menu, keyboard, layout, output and saving matrix still passes. Move the final tour bridge in M14.

**TDD evidence.** `9cdea79` required isolated surface mounts before `63c44f4`. `target/m13-controls/matrix.log` records 410 passing browser cases on both themes. `3483729` prohibited the remaining controller and `c668d70` exposed the need for a second UI action to mark edits. `9a443db` made the workspace the sole owner of the document and edit effects. Restore the entire preceding web tree for rollback.

### M14 · Isolate the guided demo

**Depends on** M08, M13 · R8

- [x] **Fail first.** Start from an unsaved project with a pending query, preview and private connection. Stop during a create, make cleanup fail, deny the sample and take the original catalog offline. Compare application data and restored visual state independently.
- [x] Put control driving, scenario metadata, panel presentation and session ownership in separate modules. Keep real interactions and the public demo façade. Reject personal submissions and preference changes in the tour. Wait for known writes and remove only owned IDs.
- [x] **Done when** all 26 baseline scenarios and safety cases pass on both pages and applicable profiles, including the database switch. Report any cleanup failure. Prove that a same-named user query survives.

**TDD evidence.** `b77b218` specified cleanup by owned ID. `c1427ba` caught saved SQL in recent rows and four preference writes during a tour. `9a443db` separated the real-control driver, registry, panel, coordinator and suspension. All 30 safety cases passed across the two pages in `target/m14-bind/matrix.log`. Restore the tour with its matching bootstrap and workspace.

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
- [x] Reconcile C21 explicitly. The current [C21 case](../../../qs-api/src/test/java/com/unify/querystudio/server/browser/NewConnectionCases.java#L136) expects the personal PostgreSQL entry to exist after cancelling the unsaved-work dialog. Preserve that test for extraction. In the separate protocol change, update both route expectations and the checklist to require no entry after cancellation. Keep the original design and cleared password assertions.
- [x] Break the registry/pool cycle. Move identity and HTTP translation to adapters. Keep validation and a bounded, owner-scoped registration lifecycle in the application. Agree the additive P1 staging contract before changing requests. Keep old clients compatible through rollout.
- [x] Prepare all personal targets for one project under one owner-bound attempt. Permit catalog and restore checks against those private targets. Commit the entire set and workspace together. Test abort, expiry and lost acknowledgement without replacing any live pool on failure.
- [x] **Done when** real SQLite and PostgreSQL tests cover wrong targets, registration races, pool replacement, interruption and cleanup. Verify 64 MiB uploads, 192 KiB chunks, 256 KiB HTTP requests, and that cancelled switches leave the prior target usable.

**TDD evidence.** Both C21 runs in `46a1dd0` recorded a credentials POST before consent. A private candidate returned 200 outside its attempt. In `6662aa2` the integrated run passed 44 Java and 185 Node tests including expiry, consent and replacement. Retain compatibility endpoints during rollback. Verify the full transfer limits and interruption cases separately.

**TDD evidence.** The M08 run passed all eight personal-connection checks. The 64 MiB test transfers every byte in 192 KiB or smaller requests, runs a query, and deletes the target. The separate request-limit test checks a 413 response using HTTP Expect Continue before sending an oversized body.

### M17 · Extract design and catalog application services

**Depends on** M15, M16, M18 · R9

- [x] **Fail first.** Assert status, diagnostics, cell ranges, revision echo, timing header, lazy fields, drift and alias behavior at the HTTP edge. Use golden SQL and real dialect fixtures for semantic comparisons.
- [x] Move coordination out of catalog, functions, SQL and design resources. Keep DTO mapping at the edge. Preserve recoverable 422 designs, saved-query visibility, heading reads and Calcite's authority. Use the M18 execution boundary for headings.
- [x] **Done when** contract tests pass with unchanged public payloads, both dialects preserve query meaning and the existing warm median checks remain below 200 ms, including the 1,000-table fixture. Record end-to-end interaction timing separately.

**TDD evidence.** `50ffd65` required application services behind the HTTP resources. `11d1a2e` introduced those services and passed the catalog, design, parse and responsiveness suites in `target/m18-services/matrix.log`, including the 1,000-table fixture. `3ed988f` then required a single Fill from data command that cannot overwrite newer headings. `501cbb5` moved that command to the workspace. Retain the shared execution boundary when reverting a design resource.

### M18 · Extract preview execution, cancellation and audit

**Depends on** M08, M15, M16 · R8–R9

- [x] **Fail first.** Cover denied, malformed, duplicate ID, invalid parameter, cancellation, timeout, database failure, truncation and success. Assert required audit outcomes and cleanup for query, table and crosstab paths.
- [x] Move run coordination to an application service. Retain different heading and preview policies, owner-only cancellation and compile-before-run. Introduce a compatible structured parameter error and remove the browser wording dependency after both sides support it.
- [x] **Done when** real driver, registry, audit and owner tests prove bounded reads, released resources and stable error responses. Verify the headings policy uses the same authorization boundary with its own audit action.

**TDD evidence.** `50ffd65` rejected unclassified compiled code. `f454ad2` exposed missing parameter identity and audit records for malformed or duplicate attempts. `11d1a2e` moved coordination into PreviewService, with shared execution and separate audit actions for headings. All 120 server checks passed in `target/m18-services/matrix.log` with retries disabled. Revert resources and application services together, keeping the additive error field available to clients.

## Completion criteria

### M19 · Remove bridges and qualify both pages

**Depends on** M00–M18

- [x] No duplicate designer logic, legacy exceptions, reverse imports, cyclic dependencies or shadow implementations. Inspect direct and indirect dependencies. Confirm no component receives a mutable domain object, database client or catch-all service bag.
- [x] Reconcile the original source inventory against final owners and record removals. Cross-reference updated project, technical, UI, demo and operational documentation. Keep the old inventory and its line numbers as the baseline.
- [x] Run the following from a clean disposable checkout with Java 25, Node and Docker. Run one Quarkus test process at a time. Require successful Java and Node tests and 100% line and within-line JavaScript coverage of the expected production modules. Check per-route execution against M00.

```sh
mvn install "-Dui.js-coverage=target/js-coverage"
cd qs-server
npm run browser-coverage
```

- [x] Complete the [P1 Seattle journey](production-implementation-plan.md#switch-and-upload-contract) on both targets, plus the separate two-customer sample project. Save, restart, recover, switch, cancel, reopen both copies and compare values, versions and layouts. Record keyboard, focus, contrast and responsive evidence on both themes.
- [x] Restore the prior entry wiring in a disposable build and reopen a v1 project. Revert a failing extraction as a unit. Do not roll back working data or rewrite applied migrations. If an additive protocol has shipped, retain old-client compatibility until rollout closes.
- [x] Report remaining access, retention and operational risks against P2–P5. Passing this phase means the architectural boundary works. Production release still requires the separate rollout decision.

#### Qualification evidence

**Ownership.** [The baseline inventory](../../modularisation-inventory.csv) keeps the original six columns and 383 ranges. Its new columns record moves, removals and multiple owners where necessary. The [design](modularisation-design.md) and [technical reference](technical-design.md) describe the current code. The [File checklist](ui-concept-specification.md), [project format](projects.md) and [tour map](demo-coverage.md) define the user-facing checks. Disposable logs under `target/` are local build products.

**Boundary checks.** The initial full run caught a stale assertion for the deleted controller. `2761108` checks that each page loads bootstrap, workspace and workbench exactly once, loads no old controller, then disposes and remounts the designer. The compiled package check in `47149f7` exposed a dependency cycle between design and preview. `41d3d80` moved the shared ports to `application.execution`. The JDK dependency report now shows both consumers pointing to those interfaces and no path back to them. Browser checks traverse relative import and re-export paths, reject forbidden globals and exercise immutable models and contradictory control inputs.

**Clean build.** The disposable `target/m19-release` checkout ran the commands above with Java 25, Node 24.11.1, Docker, offline Maven dependencies and Surefire retries disabled. All 1,777 Java tests passed, including 1,097 Chromium cases. All 245 Node tests passed. `matrix.log` holds the reactor results. `qs-server/coverage.log` confirms execution of both entry modules, 1,097 of 1,097 browser cases and 100% line and within-line coverage across 41 production modules. The JS tests were extended during the run after comparing the production tree byte for byte. The coverage check used a single fingerprinted browser run.

| Route | Default | OnPostgresql | TwoDatabases | Samples | Executed | M00 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `/` | 265 | 244 | 21 | 18 | 548 | 543 |
| `/unify.html` | 266 | 244 | 21 | 18 | 549 | 544 |

Both themes passed all 26 tour scenarios on SQLite and PostgreSQL and the 18 mixed-profile tests per page, including the database switch. D11–D22 cover ownership, interruptions, blocked previews, failed cleanup and offline restoration. Each page passed 16 keyboard and 29 layout cases per dialect. K2 and K6 checked 4.5 to 1 panel and text contrast. K8 checked focus indication. K9 changed the viewport from 1440 × 1000 to 320 × 640 and checked horizontal scrolling stays within the relevant panels. K10 checked control borders, grips and grid focus at 3 to 1. The extra Unify assertion checked branding.

The final server measurements were 13 ms median for SQLite compilation, 23 ms for PostgreSQL, 7 ms for the 1,000-table catalog and 15 ms for compilation against it. In this run the twelve Seattle interactions took 62.0–126.7 ms each from Run to four visible rows.

**Follow-up browser assertions.** After the full suite, `f6e56c2` strengthened C20, C26 and F8 on both pages. `target/m19-controls/matrix.log` records 14 passing Java checks including the eight selected browser cases, followed by 245 passing Node tests. The real buttons cleared history while retaining the databases, cancelled creation before selecting a target and blocked cancellation while publishing a staged target. The production sources were unchanged.

**Server restart and recovery.** `22e1108` extends the shared project and switching cases. The first clean run lacked the locally generated databases. The retry also selected a file before the reconnect form was visible. The corrected tests generate both files with NorthstarDatabase in a temporary directory, wait for the form and verify the published state. The capture run in `target/m19-restart/matrix.log` passed all 13 checks. A second Java process, new browser contexts and a fresh application store passed all six replay checks in `target/m19-restart/replay.log`.

To repeat, keep a disposable PostgreSQL 18 test instance available on loopback. Supply its mapped port and temporary postgres account password through `QS_RECOVERY_PG_PORT` and `QS_RECOVERY_PG_PASSWORD`. Set `QS_RECOVERY_CAPTURE` to a new absolute directory. Run the following from the root.

```sh
mvn -pl qs-server -am test "-Dsurefire.failIfNoSpecifiedTests=false" "-Dtest=ProjectTest#f1_*+f2_*+f3_*,DemoSafetyTest#p1_*,BrowserMatrixTest"
```

Unset the capture variable and set `QS_RECOVERY_REPLAY` to the same directory. Run again with the selector `ProjectTest#f1_*+f2_*+f3_*`. Retire the disposable database and clear the temporary credentials afterwards. F1 verified the original value 73 with two versions and the independent copy 95 with three. F2 rejected a different database, failed the last restore, checked the server for a missing target and an empty candidate library, then reopened and ran the dependent query. F3 verified the empty password field, manual sign-in, result 101, saved AutoJoin setting and target switch. Its second open ran with IndexedDB blocked.

**Seattle orders.** Each page ran the configured sample on SQLite, the second sample on PostgreSQL and the two actual SQLite uploads. Every case checked the reference JDBC query, generated SQL and four displayed tuples including multiplicity. It moved the Orders card, cancelled a switch, saved during the second switch, checked the alternate library, returned and verified layout, criteria, rows and two versions. The sample project in F5 separately returns Amelia Chen and Mia Johnson. Capture measurements from Run to four visible rows were 89.9–218.9 ms over twelve interactions. These include Chromium and Playwright overhead. The server warm median checks use a separate clock and a 200 ms threshold.

**Rollback.** A disposable build replaced the entire browser tree and matching Node tests with the pre-extraction revision `e500fa0`. It retained the current Java services and V7 migration. Both pages passed F1 and F5, four browser cases in `target/m19-rollback/matrix.log`, with retries disabled. Restore the client as one versioned set of HTML, styles and modules. Keep the newer server and preserve scoped write receipts and connection attempts during rollback. Never reverse a data migration to change a page.

**Release boundary.** The [production plan](production-implementation-plan.md) remains the release authority.

| Gate | Outstanding decision or evidence |
| --- | --- |
| P2 | Stable identity migration, revocation of history access, sharing and fine-grained controls. Owners can still list and export their own history after losing target access. Agree retention for audit SQL, receipts, uploads and abandoned workspaces. |
| P3 | Human screen-reader and forced-colour review, native OS chooser testing and staging database login. Browser automation supplies files to the real file input through Playwright. |
| P4 | Qualify the packaged candidate, deployment limits, monitoring, audit failure handling, backup restore and multi-instance behaviour. Personal connection state is local to a server instance. |
| P5 | Pilot observation, incident criteria, named rollback owner and release approval. No production deployment or permission expansion was performed. |
