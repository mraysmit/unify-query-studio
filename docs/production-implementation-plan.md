# Query Studio production implementation plan

19 December 2026 · Proposed work after phases 0–6 · Baseline `52c9a12`

**20 December 2026 sequencing update** — Start the [modularisation tasks](modularisation-tasks.md) with M00–M01 before reorganising the two designers. Use M06 for the shared chooser and M16 for the P1 switch protocol. The [design](modularisation-design.md) also covers the new [project lifecycle](projects.md). The production milestones and release checks below remain open.

**First deliverable**

A person can open Northstar without finding a file on disk, build the pictured Seattle query, save it, switch to the archive and find the original query again. Canceling at any point leaves the current work intact. Ship this journey on both designer pages before broadening access.

**Production release**

A signed-in user can perform the same work against an authorised database. Another user cannot see or alter that work by changing accounts, reopening a browser or guessing a query ID. The team can operate, upgrade and recover the service with evidence from a production-like environment.

The [original delivery plan](technical-design.md#delivery-plan) records a working implementation through phase 6. Keep the existing modules, both pages, migration history and executable tests. This plan identifies added work and how to qualify existing behavior. All milestones below are open. The [security review](archive/security-review.md) and [accessibility audit](archive/accessibility-audit.md) were performed, with open findings. Their dates alone do not establish release readiness.

## Release sequence

| Milestone | Deliverable | Depends on | Accountable roles | Exit evidence |
| --- | --- | --- | --- | --- |
| P0 | Reproducible baseline and agreed behavior | Current branch | Product, QA, engineering | Clean build report, screenshot inventory, decision log |
| P1 | Correct open, edit, switch and return journey | P0 | UI, server, QA | Recorded desktop walkthrough and passing cancellation tests |
| P2 | Stable identity, permissions, resource limits and audit | P0, coordinate upload contract with P1 | Server, identity team, DBA | Two-user tests, migration rehearsal and closed review findings |
| P3 | Qualified designer, SQL and accessible UI | P1, policy checks from P2 | Designer, compiler, QA | Both pages and dialects pass the qualification matrix |
| P4 | Deployable and recoverable release candidate | Packaging can begin at P0, qualification needs P2 and P3 | Platform, DBA, QA | Staging deployment, restore and rollback records |
| P5 | Restricted pilot, then production rollout | P1–P4 accepted | Product, operations, support | Pilot results, incident owner and release decision |

Start P1 and P2 in parallel after P0. Agree on the pending-connection API before implementing upload cancellation. Complete the identity migration design before changing stored connection IDs. Run P3 checks continuously and repeat on the exact packaged candidate. A successful demo closes only P1.

Plan by completed milestones. Team size, deployment environment and the number of existing owners to migrate are unknown. Estimate calendar dates at P0 once those inputs and a measured build time are available.

## Scope and decisions

| Decision | Proposed starting position | Confirm by |
| --- | --- | --- |
| Product boundary | Query Studio produces validated dialect SQL and typed parameters. Preview is bounded and read-only. Unify owns operational runs. Exclude pipeline editing, scheduling, exports, federation, DDL and data changes. | Product and Unify integration owner at P0 |
| Pages | Use `/unify.html` for the Unify walkthrough and retain `/` and `/index.html`. Same behavior, distinct visual treatments. Keep current routes and choose the entry link in deployment configuration. | Product at P0 |
| Access | Pilot with private saved queries on authorised connections. F8 sharing and finer table and column controls remain explicit work below. An audience that needs either must wait for that capability. | Product and data owners before P2 |
| Personal connections | Preserve opt-in roles. Pilot on one instance with private temporary uploads. Reserve the two Northstar IDs for disposable, explicitly configured samples. Never install samples as ordinary production data. | Operations and data owners before P2 |
| Operating envelope | Agree expected concurrent designers, target sizes, audit retention, staging data, recovery time and maximum tolerable data loss. Record measured limits and owners in the runbook. | Operations and DBA before P2 load tests |

### What governs the build

1. Use the [technical requirements F1–F8 and N1–N5](technical-design.md#requirements) and [architecture](images/architecture.png) for system responsibilities. Use the latest [UI checklist](ui-concept-specification.md#behaviour-checklist) and [Access reference](access-reference.md) for interactions. Record a proposed behavior change in the checklist before implementing it.
2. Use the [screen layout](images/ui-screen-layout.png) for the query window, the latest U10–U11 decisions for Unify styling, and the [illustrated UX review](archive/ux-review-2026-12-19.md) for defects to reproduce. Its screenshots capture the 19 December build. Recheck each issue on the current pages. Use the [original HTML mockup](../query-studio.html) for design intent only. The later single-window views supersede its stacked output layout. Preserve standard SQL and Calcite semantics.
3. The [demo coverage map](demo-coverage.md) assigns scenarios and browser-only cases. Keep private data, failure injection and destructive checks in isolated test fixtures. Update the map with every behavior change.

## P0 · Establish the baseline

- [ ] Build a clean checkout with JDK 25, Maven 3.9+, Docker and Node 22+. Use the [repository build instructions](../README.md#building-and-testing) and record revision, tool versions, test results, coverage and elapsed time. Investigate existing failures separately.
- [ ] Generate both SQLite files under [the project samples directory](../README.md#running-the-designer-locally). Check four tables, distinct upload identities and preservation of existing files. Prepare a disposable PostgreSQL target, a **separate** PostgreSQL application database and two identities with different roles.
- [ ] Capture start, Open, empty design, populated design, SQL, results, conflict, drift, switch and demo states on both pages. Start at 1440 × 900 and 1280 × 720. Repeat with keyboard and zoom. Include loading, denied, failed, empty and retry states in the checklist. Record the expected focus after each dialog.
- [ ] Inventory existing saved owners and versions, target roles, personal uploads, identity provider, production secrets provider and packaging environment. Resolve the scope decisions above. Assign a named owner to each open finding.

## P1 · Build the first production journey

Work in the following order. Each row is an independently testable change. The IDs in this plan are work items, not replacements for existing checklist IDs.

| Item and evidence | Implementation | Acceptance test to write first |
| --- | --- | --- |
| 1A · [Source selection](images/ux-open/02-open.png) · C1, C9, C20–C25 | Inside **Open database**, expose SQLite file, PostgreSQL and Demo databases as labelled choices when authorised. Put the two samples only in the demo choice. Show filename, optional display name, read-only copy and lifetime for SQLite. Use **Database name** in the PostgreSQL form. | With a fresh account, find the archive from the dialog without the file picker. Test personal-only, sample-only, both and neither. No shortcuts or Watch a demo on either landing screen. |
| 1B · [Current database](images/ux-open/23-same.png) · C11–C12, C26 | Put read-only current database context above **Queries in …** in File → Open, including a demo label when appropriate. Show original basename and upload time for copies, safe server label and database for PostgreSQL. Resolve duplicate display names and confirm an intentional rename. | Open two distinct files under the same label. Identify both from the list and the active database after switching. Reopening identical bytes preserves saved work. Changed bytes remain a separate snapshot. |
| 1C · [Unsaved work](images/ux-open/11-switch.png) · C13–C19, Q3 | Use one switch workflow for start, File, title bar, recent items and samples. Name the source, destination and query in the prompt. Make the effect of Save, Discard and Cancel explicit. | Cancel from a dirty design and unfinished SQL. Keep text, selection, search, results and connection count. Save writes to the original database. A failed save, conflict or bad destination keeps the original workspace. |
| 1D · [Upload cancellation](images/ux-open/12-cancel.png) · C14–C15, C19–C23 | Implement the pending-connection contract below. Keep Cancel and Escape available during upload, validation and opening. Show progress, then an actionable retry on failure. Clear passwords. | Hold each request, cancel, start a second attempt and release the first. Only the second may open. A canceled creation consumes no connection slot. Verify temporary file and pool cleanup. |
| 1E · [Returning to work](images/ux-open/17-recent.png) · C3–C4, C26, Q1–Q15 | Keep last ten successful manual opens per account and browser, newest first. Exclude reserved samples, auto-open and tours. Distinguish **Clear history** from **Forget**. Make the most recent saved query easy to reopen without replacing a new design. | Close, reload, change account, revoke access, restart and reconnect. Only authorised entries appear. Clearing history leaves connections and queries. Forget removes the personal copy. The same file can recover its saved work. |
| 1F · [First Run](images/ux-open/22-empty.png) · V1, G1, R1, S6 | Guide users from adding a table to adding a field. Show Ready to run only after validation. Keep the editable view visible on local errors. Reveal a newly added card. Correct the quick guide for selecting, opening, dragging and adding tables. | Run on an empty design, add Customers, double-click city and run again. The grid stays reachable without a manual view switch. Preview returns 12 rows. Preserve the SQL-only route and keyboard shortcuts. |
| 1G · [Demo exit](images/ux-open/27-demo-overlap.png) · D1–D22 | Add a direct action for one scenario while preserving Run all. Close the idle chooser on Escape and File → Close. Keep Stop and restore behavior for active tours. | Run only **Switch databases and keep your edits**. Test two samples, one and none. Close with the chooser expanded and minimised. The start screen is clear, focus is restored, personal connections and user queries are unchanged. |

### Switch and upload contract

Extend `PersonalResource`, `PersonalConnections` and the shared connections workflow. Both pages use the shared HTTP adapter and connection chooser. Agree request and response examples plus compatibility tests before changing endpoints.

1. **Choose locally.** Collect the intended destination. Resolve unsaved work before sending a new file or credentials. A successful Save is durable even if switching later fails. Discard takes effect only after the replacement workspace is ready.
2. **Prepare privately.** For new personal connections, stage chunks or PostgreSQL validation under an expiring opaque attempt ID bound to the signed-in owner. Keep the 64 MiB file cap, 192 KiB chunks and 256 KiB request limit. Bound total staged bytes and attempts. Return safe display metadata and enough information to resolve an existing connection without overwriting it.
3. **Read and commit.** Validate the candidate catalog and permitted query list before publishing a replacement. Existing authorised connections skip staging. On the server make commit and cancel mutually exclusive and idempotent. Handle a lost commit response by looking up the attempt outcome. Keep the old connection usable until commit. Update the client workspace and history exactly once for the current attempt.
4. **Cancel or expire.** Abort client requests, release staged resources on the server, expire abandoned attempts and ignore late browser responses. If commit wins the race, show the actual outcome. Do not report a successful cancellation after publication. Verify cleanup on process restart and invalid uploads.

The [modularisation qualification record](modularisation-tasks.md#qualification-evidence) covers the automated two-page journey and records the separate release checks that remain.

**P1 witness test.** Recreate the [layout example](images/ui-screen-layout.png) using Customers joined to Orders on customer_id. Show name, city, order_date and total, enable Totals with Group By on those columns and enter `'Seattle'` in city. Compare the four tuples below without relying on row order, preserving duplicate counts, using the [Northstar fixture](../qs-testkit/src/main/resources/testkit/northstar.json). Also compare the generated SQL result against an independent reference query on each dialect.

| Name | City | Order date | Total |
| --- | --- | --- | ---: |
| Amelia Chen | Seattle | 2026-10-03 | 248 |
| Amelia Chen | Seattle | 2026-10-18 | 69 |
| Mia Johnson | Seattle | 2026-10-25 | 218 |
| Mia Johnson | Seattle | 2026-11-12 | 199 |

Save as **Seattle orders**, edit, cancel a switch, then save and switch. The archive must open without the original query in its list. Return to the original, reopen the saved version and verify layout, criteria and results. Repeat by browsing both actual SQLite files. An uploaded file is a personal connection even if its filename happens to be Northstar.

## P2 · Qualify multi-user access

Use the [archived review’s open findings](archive/security-review.md#open-to-settle-before-other-users) as a tracking list. Recheck each against current code, including personal connections added after the review. Close each with a test, deployment evidence or an explicit restriction on who may use the release.

| Work | Implementation boundary | Evidence required before pilot |
| --- | --- | --- |
| Identity and ownership | Configure intended audiences and stable subjects for browser and bearer identities in `qs-server`. Use a consistent owner key across queries, versions, audit, cancellation, personal connections and browser history. Scope automatic reopen, preferences and parameter state by account. | Wrong-audience requests fail. Browser and API agree on ownership. A renamed account keeps its queries. A reused display name and a second login in the same browser inherit nothing. |
| Existing data | Rehearse a forward Flyway migration after V5 against a restored application database. Map historical owners to verified identities. Preserve prior audit attribution. Personal connection IDs depend on the owner and target, so support verified relinking on reconnect. | Compare owner, query, version and audit counts before and after. Quarantine ambiguous mappings for manual resolution. Confirm that a reconnect resolves the original queries only for their owner. |
| Permissions and secrets | Recheck grants on list, history, open, nested saved sources, catalog, compile, preview, headings and cancel. Protect cookie mutations, isolate dev sign-in, require production credentials and separate configured secrets from JDBC URLs. Use approved PostgreSQL targets and read-only database roles. | Test revoked access, use-only and run roles, another account, missing secrets and disabled personal roles. Verify UI, API, logs and browser storage contain no credentials. Verify deployed target permissions with the DBA. |
| Fair use and failure handling | Limit per-user previews, heading reads, request rate, design complexity and upload resources. Reserve catalog capacity. Preserve server caps and cancellation. Map database errors to safe messages and correlate support details with a request ID. | Concurrent previews by one account leave another able to browse and compile. Test saturation, timeout, early cancel, retry and cleanup. No abandoned statement, connection slot or file. |
| Audit and operations | Exercise `AuditLog`, `RunsResource` and `DesignResource` for preview and heading outcomes. Decide retention, audit store access, treatment of SQL literals and behavior when audit writes fail. | Check success, refusal, invalid input, timeout, failure, cancellation and unavailable targets where applicable. Reconcile attempts to records without logging passwords or parameter values. |

**F8 completion and fine-grained access.** Private ownership is the initial pilot boundary. For audiences requiring restricted objects, implement policy-aware catalog discovery and server validation for tables and columns, including wildcards, joins, saved sources and drift. For sharing, define owner, reader and editor rights, version visibility, revocation and conflict rules. Add grants through Flyway, enforce them in query and history services, then build Share and revoke controls. Sharing a query must never grant access to its database or personal credentials. Test two users with different grants before enabling this capability. Record any agreed deferral in the release manifest. Do not mark F8 complete while sharing is excluded.

## P3 · Verify the rest of the designer against the designs

This is the regression matrix for existing features. For any gap, add a failing example and implement it in the indicated component. Use both [Access-style](../qs-server/src/main/resources/META-INF/resources/index.html) and [Unify-style](../qs-server/src/main/resources/META-INF/resources/unify.html) pages. Exercise SQLite and PostgreSQL for shared behaviors. Use dedicated profiles for permissions, uploads and switching between targets.

| Requirement and checklist | Product evidence | Primary checks |
| --- | --- | --- |
| F1–F2, C, L, U10–U11 | Authorised startup, schema search, lazy catalog, table tabs, ribbon, File and focus match the current layout. | Connecting, ChoosingADatabase, NewConnection, Layout and UnifyStyle browser suites |
| F3–F5, V, G, M | AutoJoin and outer joins, duplicate sources, aliases, field selection, criteria rows, expressions, totals, Top Values, properties, parameters and crosstabs retain meaning after edits. | Canvas, Grid and Menu suites, `DesignRoundTripProperties`, `DesignMeaningProperties` |
| F6, S, N2 | Round-trip representable SQL without losing joins or filters. Keep valid unrepresentable SQL editable in SQL view. Keep invalid drafts recoverable. Verify dialect SQL and bind order. | `GridSqlTest`, `SharedSuiteTest`, golden SQL diffs and real result comparisons |
| F7, R, N3–N4 | Preview matches the design, uses typed parameters, handles nulls, precision and binary values, reports truncation, and stops on cancellation or timeout. Preview limits stay out of delivered SQL. | Output, RunBounds, RunsResource, SavedQueryRuns and AuditLog suites |
| F8, Q, N1 | Save, reopen, rename, delete, dependency tracking, optimistic conflict and schema drift preserve historical versions and ownership. Sharing has the separate gate above. | Saving, SavedQueries, SavedQuerySources, DriftCheck and Permissions suites |
| K, L, M, D | Keyboard-only and pointer workflows, zoom, high contrast, dialog focus and demo isolation on both visual treatments. | Keyboard, Layout, Demo and DemoSafety suites plus manual evidence |
| N5 | Warm median below 200 ms for typical design-to-SQL requests on SQLite and PostgreSQL and the large-catalog cases. Record end-to-end typing latency and tail latency separately. | `ResponsivenessTest` with the 1,000-table fixture and P2 load report |

**Manual checks.** Finish the [accessibility audit follow-up](archive/accessibility-audit.md#still-to-check-by-hand) with a screen reader, Windows contrast themes, text spacing, dialog focus and announced field errors. Include keyboard-only joining, editing, switching, conflict resolution and recovery from an invalid query. Retain the 320-pixel reflow checks for the relevant forms. Run the real Windows file chooser and a PostgreSQL login against a staging target. Record browser, viewport, zoom, input method, screenshots and unresolved defects.

**SQL handoff.** Verify a saved version recompiles to the expected parameterised target SQL, ordered bind metadata and target dialect. Recheck dynamic crosstab headings against the catalog and data at compile time. Agree a versioned example with the Unify consumer before promising integration. Keep canonical SQL, generated SQL and the limited preview distinct. Any new transport or publishing endpoint needs a separate contract.

## P4 · Package and rehearse the release

- [ ] **Continuous integration.** From a clean workspace run the full reactor, unit tests and browser checks below. Archive test and coverage reports, golden SQL changes, visual comparisons and the exact source revision. Build the Quarkus application once and promote the same versioned artifact through staging and production.
- [ ] **Deployment.** Supply a production configuration example without secrets, including HTTPS, identity provider, application database, permitted targets, limits and audit policy. Check that test-only database cleaning, dev sign-in and loopback exceptions are absent. Add readiness checks for required services and separate diagnostics for optional targets.
- [ ] **Runtime state.** Personal pools, temporary files, pending opens and live cancellation handles belong to the serving process. For the proposed single-instance pilot, verify restart and recovery messages. Before adding replicas, prove request routing for each operation, global quotas, failover, orphan cleanup and cross-instance cancellation. Affinity alone does not recover a lost process.
- [ ] **Observability.** Track open and compile latency, preview outcomes, refusals, pool wait, active uploads, temporary disk usage, audit failures and connection expiry. Assign alert owners and test each operator action with a controlled staging failure.
- [ ] **Recovery.** Back up the application database, restore to a separate environment, apply migrations and compare ownership and version histories. Rehearse rollback to the previous compatible artifact. If a migration prevents rollback, stop writes and rehearse a forward repair or controlled restore with post-backup changes reconciled. Record recovery time and data loss against P0 objectives.

### Build and evidence rules

Follow the [test-first delivery rules](technical-design.md#delivery-plan) for every change including configuration. Reproduce the failure, commit the failing test, make the smallest change, then refactor with the suite green. Use real JDBC drivers, generated SQLite files, PostgreSQL containers, protocol fixtures and the existing browser harness. No mocking frameworks. Keep Quarkus in `qs-server`, plain JDBC and Flyway for application data, and Calcite as the semantic core. Keep the two UI suites aligned. Avoid a framework rewrite during qualification.

Run in a disposable clean CI checkout so previous coverage cannot contribute to the result.

```sh
mvn install "-Dui.js-coverage=target/js-coverage"
cd qs-server
npm run browser-coverage
```

Require every applicable test to pass and 100% line and within-line JavaScript coverage for both page trees. Record omissions explicitly. Retain one evidence row per work item with checklist ID, failing test revision, implementation revision, environment, report link, reviewer and disposition.

## P5 · Pilot and rollout decision

1. **Staging review.** Give a new designer the Seattle task without naming the controls. Observe discovery, correction of a premature Run, save, switch, return and recovery after an expired upload. Repeat with a keyboard user and a restricted account. Record completion, assistance and wrong-database actions.
2. **Restricted pilot.** Enable the agreed users and least-privileged targets only. Compare user-reported issues, latency, capacity and audit completeness with staging. Verify support can diagnose a failed open and recover a saved query without personal credentials.
3. **Release decision.** Product confirms the shipped scope and deferred capabilities. Engineering confirms test evidence, identity migration and access isolation. Operations confirms capacity, recovery rehearsal and rollback owner. Hold rollout for wrong-database results, lost edits, unauthorised access, missing required audit records, blocked core keyboard paths or failed recovery.
4. **Expand or roll back.** Increase access in cohorts after each review. On a stop condition, pause expansion, restrict the affected feature or targets, preserve evidence and invoke the rehearsed recovery path. Recheck saved versions, permissions and the Seattle journey before resuming.

### First product change after the shared baseline

Start **1A** after the M06 chooser extraction. Extend `NewConnectionTest` for both routes to prove the authorised source choices are discoverable without opening a dropdown or a native file picker. Keep C1 and D4 passing. Commit that failing test first. Implement the choices in the shared chooser, check keyboard navigation and update the database-switching walkthrough and demo coverage map together. This change can ship for local evaluation while P2 is underway.
