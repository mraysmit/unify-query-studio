# Query Studio modularisation review

20 December 2026 · Baseline `85a707d723568ca29384e403e13f5e9b59a668ad` · [Design](modularisation-design.md) · [Tasks](modularisation-tasks.md) · [Source inventory](modularisation-inventory.csv)

**Start by protecting the tests and sharing the implementation.** Each page has a 2,263-line controller that combines rendering, event handling, data access, editing rules and workflows. Moving functions into component files would preserve that coupling. A better first proof is to run the same connection chooser on both pages with all its decisions made outside the component.

## Scope and evidence

The [inventory](modularisation-inventory.csv) assigns every physical line of each tracked source, test, configuration, migration, example and fixture to a primary area and task. Paths and inclusive line numbers refer to the baseline. Filter by path to locate the code, or by task to find the affected areas. Ranges identify ownership for the move. A range can contain several kinds of work.

| Baseline | Files | Lines |
| --- | ---: | ---: |
| All modules under `src/main`, including testkit | 100 | 17,412 |
| All modules under `src/test`, including learning tests | 172 | 29,211 |
| Builds, package manifest, root prototype and data, delivery illustration and example project | 14 | 1,405 |
| **Total** | **286** | **48,028** |

The scan included blank lines, comments, both page variants and their tests. It excluded Markdown, images, ignore rules, untracked local databases and generated output. Markdown provided requirements and historical context. The root prototype is reference material. It does not ship as a designer.

* **Automated inspection** covered each line. A JDK 25 compiler tree walk collected imports, declarations, method ranges and invocations across all 198 Java files. JavaScript parsing covered the 25 JS/MJS files and the inline prototype. The scan marked state, DOM, storage, transport, SQL, server, database and test references. File comparisons checked the two implementations. Markers guided inspection and can match strings or comments.
* **Direct inspection** followed selected paths from controls through state changes, requests, persistence and completion. The line count measures the static scan. Potential races below are test hypotheses where indicated.
* **Local probes** exercised the actual coverage reporter, project reader, restore serializer and HTTP adapter with synthetic input. No production database or user session was modified. All 233 Node tests passed, including the existing UI checklist checks. The full Java and browser gate remains an implementation task.

## Findings in priority order

Source references below use the [browser modules](../qs-server/src/main/resources/META-INF/resources/js), their [Unify copies](../qs-server/src/main/resources/META-INF/resources/unify/js) and the [server package](../qs-server/src/main/java/com/unify/querystudio/server). The two controllers have matching line numbers. Priority expresses migration order and exposure to lost work or false assurance.

### R1 · A module move can silently weaken the checks

[Browser coverage](../qs-server/src/test/js/browser-coverage.mjs#L17) matches a single file directly under `js/` or `unify/js/`. It builds its denominator from matched scripts. A new `js/application/projects/open.js` could disappear from the report. An unloaded module can be absent altogether. [Demo coverage](../qs-server/src/test/js/demo-coverage.test.js#L11) reads two fixed files and matches scenario source text. It also expects checklist IDs in methods declared directly in two package directories. Project tests use descriptive names outside this numbered map.

**Probe** — Ran the current reporter with `--check` on a directory containing just one synthetic V8 result for `/js/application/projects/open.js` with execution count zero. It printed no module and exited successfully. This is a reproducible false pass.

**Decision** — Make the checks fail on missing evidence before moving a file. Separate the behavior-to-test mapping from directory names. Test the checker against intentionally omitted and partially executed modules. See M00–M02.

### R2 · Two copies maintain a single behavior

The browser ships 7,992 JavaScript lines. Each tree contributes 3,940. The shared project module adds 112. The copies of `api.js`, `demo.js`, `design.js`, `text.js` and `view.js` match after line-ending normalization. The sole difference in `main.js` is the project import. The pages share 209 static IDs. Unify adds the `i-down` icon.

Each controller declares 92 top-level variables and constants, including helper functions. In one copy, the scan flagged 13 outer functions or handlers containing both DOM access and a direct transport call. An overlapping set of 11 combines DOM access with storage or file handling. These counts include nested callbacks. Connection submission at 132, query execution at 697 and alias editing at 1986 all mix rendering with a round trip.

Four paired Node suites differ only in import paths. Of 25 paired browser Java files, 23 match after package normalization. `BrowserTest` differs in page URL, API root and coverage naming. `SavingTest` uses the separate server URL on Unify. `UnifyStyleTest` is unique. These are important differences to retain when sharing tests.

**Decision** — Keep routes, styling and test executions. Share behavior and test cases. Keep page URL and API origin distinct. M02, M12 and M19.

### R3 · A control can change the meaning of Save

[main.js 754–864](../qs-server/src/main/resources/META-INF/resources/js/main.js#L754) interleaves validation, compilation, naming, conflict resolution, loading and callbacks with rendering. File Save query adds separate recovery choices at 2090–2114. The quick action at 1958, ribbon commands at 2021–2025 and shortcut at 2164 choose paths independently. File New offers a choice while the design shortcut opens a design directly. These distinctions need explicit command inputs.

Saving writes `q.version`, `q.id` and `dirty` after a request. The naming dialog edits the live name before create succeeds. Save a copy clears the current ID before confirmation from the server. The project flow awaits some pending actions, but a successful save also invokes a continuation. A failure or another edit during the request deserves a controlled test.

**Decision** — Capture immutable inputs. Return a single, typed completion for the whole operation. Preserve the previous identity on failure and any newer edits on success. M03, M07–M08 and M12.

### R4 · Pending requests have unequal protection

| Path in `main.js` | Existing protection | Exposure to test |
| --- | --- | --- |
| Switch 202–241, refresh 250–258 | Opening attempt and connection object identity | Same database reopened in a different project, cancellation during prepare |
| Compile 310–332, live SQL 569–600 | Revision at edit time, live sequence and delayed hydration check | Explicit apply at 552–563 can continue against a changed editor. Field lookup at 401–404 turns failure into an empty list |
| Library 259–264, open 801–822, history 825–842 | History request counter and connection check on open | Two opens in the same visit can complete out of order. A failed list replaces the visible list with an empty one |
| Preview 654–713, table 1158–1167 | Run ID and connection check | A changed design clears results at 304–307 but an in-flight result checks only the run ID. A table key formed by joining segments with a dot is ambiguous |
| Rename 1986–1992, builder 1801 onward | Captured alias or connection ID | Rename applies a returned design to the current query. A late functions response can populate the cache under a later connection |

**Decision** — Define which request owns each state change. For writes, reconcile the real outcome even after the initiating screen goes away. M03, M06–M07 and M09–M11.

### R5 · Connection registration can precede the user's decision

[main.js 123–171](../qs-server/src/main/resources/META-INF/resources/js/main.js#L123) sends credentials or SQLite bytes, registers the result and then asks about pending work. [PersonalConnections 114–203](../qs-server/src/main/java/com/unify/querystudio/server/PersonalConnections.java#L114) checks the expected reconnect identity before publishing but can replace a matching entry and close the old pool. The later catalog and library reads protect the visible switch. They cannot undo a registration. `openProject` at 1052–1083 resolves multiple targets before the document is installed.

The existing [C21 browser test](../qs-server/src/test/java/com/unify/querystudio/server/ui/NewConnectionTest.java#L142) deliberately reuses the registered target after cancelling the switch. Changing this contract during extraction would conflict with a real assertion.

**Decision** — Extract the existing flow under characterization tests. Implement the [production switch contract](production-implementation-plan.md#switch-and-upload-contract) as a separate behavior change. In particular, cancel before submission must send no credentials or bytes. M06, M08 and M16.

### R6 · Project serialization, storage and recovery have different lifetimes

[project.js](../qs-server/src/main/resources/META-INF/resources/js/project.js) combines file validation (1–45), remote history reads and writes (46–74), browser download (75–84) and IndexedDB (85–112). [main.js 887–1083](../qs-server/src/main/resources/META-INF/resources/js/main.js#L887) also owns project state, options, dialogs, file input and scope changes. Snapshot performs one list call and a version-list call per included query. Restore performs one POST per version, each subject to the request limit. A history-length check cannot guarantee a consistent snapshot across all queries.

**Probe** — Removing the first version's `references` in a copy of Northstar passed `readProject`. The restore serializer omitted the field, while [SavedQueriesResource 138–149](../qs-server/src/main/java/com/unify/querystudio/server/SavedQueriesResource.java#L138) requires it. An extra version property also survived reading. The browser can cache the input object. A file should be normalized before reconnection, cache writes or restore.

The page requests a download with an anchor click and immediately marks the document saved. It cannot observe completion on disk. Workspace deletion is best effort on close and page exit. These limitations matter even with a successful happy-path round trip.

**Decision** — Split the versioned format, project lifecycle, scoped repository and browser adapters. Distinguish download requested, browser copy stored and workspace released. M04–M05, M08 and M15.

### R7 · A renderer currently decides which work is possible

[view.js 9–29, 85–132](../qs-server/src/main/resources/META-INF/resources/js/view.js#L9) owns sample eligibility, recent order, total choices and exclusion of the open saved query. `main.js` imports the sample predicate back from the renderer. [design.js](../qs-server/src/main/resources/META-INF/resources/js/design.js) already runs without the DOM, but mixes edit rules, labels, selection, layout and wire mapping. Its numeric type set comes from `text.js`. Handlers still assign join type at 481, sort and visibility at 1360–1364, query properties at 1912–1947 and name at 2142. Width changes, SQL changes and metadata changes have different consequences.

**Decision** — Define state ownership per edit. Give the renderer its exact choices, commands and flags. Keep pixel measurement, input selection, accessible names and focus there. M09–M13.

### R8 · Errors and state leak across component boundaries

* **Probe** — Providing an HTTP 200 HTML sign-in body to the real [API adapter](../qs-server/src/main/resources/META-INF/resources/js/api.js#L8) yielded `ok: true` and an object where the library expects an array. Body reads can also reject outside its fetch catch. Preserve the useful design in a 422 parse response when fixing this.
* `main.js` 667–673 extracts the rejected parameter name from English prose. The prompt at 680–694 also stores values in a session-wide map keyed only by name. Options and pane settings parse storage directly during initialization. Recent files use an account scope, but several other keys do not. Test malformed storage and two accounts in a shared browser.
* At 1162 the table path constructs SQL in a UI handler. At 1165 it caches rendered HTML as the table model. Tour suspension at 2188–2206 retains DOM nodes alongside query data. The tour also swaps the active server to the standalone library and later deletes returned IDs. A lost create response can leave work behind.

**Decision** — Decode transport outcomes once, scope preferences explicitly, keep data separate from a visual snapshot and preserve cleanup by owned ID. M04, M11 and M14.

### R9 · Server delivery types have spread beyond HTTP

[SavedQueryStore 1–85](../qs-server/src/main/java/com/unify/querystudio/server/SavedQueryStore.java#L1) reads a Vert.x request to bind workspace values, returns records nested in a resource and throws HTTP exceptions. `Catalogs` uses the same resource record. `PersonalConnections` consumes and produces resource types. `TargetDatabases` and `PersonalConnections` refer to each other. The former looks up personal connections and the latter calls its pool factory.

`DesignResource` combines wire mapping, authorization, schema resolution, canvas edits, diagnostics and a bounded audited headings read. `RunsResource` orchestrates saved-version lookup, validation, binding, limits, execution, audit and error translation. Its duplicate-run branch returns after creating a handle. Check resource release and audit expectations for that path and malformed attempts before moving it. Saved query list and history use owner/workspace predicates while a single query read also resolves target access. Characterize the revocation policy explicitly.

**Decision** — Isolate scope, application records and services inside `qs-server`. Preserve ownership predicates, target authorization, SQL validation, locks, timeouts and audit semantics. M15–M18.

## Boundaries worth keeping

| Area | Evidence and disposition |
| --- | --- |
| `qs-design` and `qs-compiler` | `Canvas`, `CellSql`, `DesignToSql`, `SqlToDesign`, `DesignCompiler`, `QueryCompiler` and `SavedQuerySchema` already own semantic work. Preserve parameter naming, diagnostics, saved-source expansion and the independent meaning and round-trip properties. File size alone does not justify splitting these algorithms. |
| `qs-catalog`, `qs-dialects`, `qs-execution` | Keep lazy metadata, dialect rendering, read-only connections, binding, typed rows, bounded reads and cancellation here. The scan found no Quarkus or JAX-RS dependency in these modules or the two above. |
| Database and identity | V1–V6 preserve the library and separate physical keys from logical query IDs. Keep authenticated identity independent of file contents. Carry the [security review](archive/security-review.md) and [accessibility audit](archive/accessibility-audit.md) into release qualification. |
| Test assets | Keep learning probes, testkit, golden SQL for both dialects, fixed seeds, separate hunt, real JDBC, Quarkus and both route executions. The prototype and static delivery diagram supply context only. |

The [design](modularisation-design.md) assigns each decision to one owner. The [task sequence](modularisation-tasks.md) specifies how to prove a boundary works before deleting the old path.
