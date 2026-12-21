# Query Studio production implementation plan

21 December 2026 · Proposed architecture and delivery order · Starting revision `3f89475`

## Decision

**A Java server owns all Query Studio behaviour and processing. A Java API exposes that behaviour. A separately built browser UI presents it.** A Java test must be able to open a project, edit a query, run it, save, switch databases, cancel and recover work without starting HTTP or loading JavaScript. An HTTP client must then be able to do the same without reproducing the rules in that test.

The [M00–M19 work](modularisation-tasks.md#qualification-evidence) established a useful regression baseline. The browser still coordinates editing, project import, save and switching. Some REST resources still call the compiler and store directly. This plan supersedes the earlier allocation of those responsibilities. Preserve the tested behaviours while moving their ownership.

### Three build boundaries

```text
qs-ui       Browser application, two themes, one typed HTTP client
   |        HTTPS /api/v1, described by OpenAPI
qs-api      Java REST resources, authentication, wire types, error mapping
   |        In-process calls through public Java use cases
qs-server   Java application services, domain model, engines and adapters
   |        JDBC, application store, target databases, staged files and audit
```

Use one Java deployment initially. The Quarkus launcher in `qs-api` assembles the server and serves the versioned UI bundle on the same origin. Keep the server independently executable in plain JVM tests. Separate builds and release identifiers allow independent testing without introducing a network hop for each edit. Keep Java 25, Maven, Calcite, JDBC and Flyway. Migrate the native browser modules to the shared React stack in stages.

| Deliverable | Owns | Enforced boundary |
| --- | --- | --- |
| **Java server** · `qs-server` | Public Java records and use cases for workspaces, editing, projects, connections, saved queries, execution and demos. Internal services implement policy, transactions and lifecycle. Reuse `qs-catalog`, `qs-design`, `qs-compiler`, `qs-dialects` and `qs-execution`. Keep storage, pools, file handling and audit behind server interfaces. | Application and domain packages have no dependency on HTTP, JSON transport, Quarkus, UI or concrete adapters. External formats such as the project file have their own server codecs. Only the Java facade and construction factories are public to other modules. |
| **Java API** · `qs-api` | Authenticate, derive a trusted principal, enforce transport limits, decode requests, invoke the server, map typed outcomes, stream results and publish the contract. Isolate CDI, runtime configuration and lifecycle in a bootstrap package. | Only bootstrap can call server factories. Resources depend on public use cases. No SQL, JDBC, repositories, design rules, grant decisions, multi-step workflow coordination or transaction control in resources. |
| **Production UI** · `qs-ui` | Own the HTML, styles, assets, components, accessibility, navigation, focus, keyboard, file picker, download, clipboard and visible feedback. Use React and strict TypeScript with a client built on generated OpenAPI types. Maintain one component set for Access and Unify. | Only the client adapter makes HTTP requests. Components receive display data and send user intentions. No domain model, SQL generation, project codec, authorisation, persistence rules or second state machine in JavaScript. |

Enforce dependencies in CI with Maven dependency checks, Java package/bytecode tests and a browser import graph. Fail on resource-to-engine or store imports, server-to-API dependencies, direct component requests or private client policy modules. Also check behaviour through the public facade. Import checks alone cannot detect rules copied into event handlers.

### Shared production baseline · 1

Unify, Unify Query Studio and annper share this target. Each product builds, deploys and owns its data independently. Compare the build manifests and acceptance evidence before claiming implementation parity.

| Area | Common decision |
| --- | --- |
| Architecture | One modular Java application per product. A headless Java core owns rules, policy and transactions. A separate Java HTTP API calls public use cases. The browser handles interaction and presentation. Only the composition root selects concrete adapters. Workers call the same use cases. |
| Java and hosting | Java 25, Maven multi-module build, Quarkus in JVM mode, CDI for wiring, Quarkus REST with Jackson, Quarkus OIDC and SmallRye Health. Keep framework dependencies outside domain logic. |
| Persistence | JDBC behind adapters. Use Flyway for application-owned relational schemas where supported. Keep product data, databases and migration histories independent. |
| API and identity | Same-origin HTTPS under `/api/v1`, SmallRye OpenAPI 3.1, generated TypeScript types, scoped authorization, revision checks, idempotent commands, correlation IDs and structured problems. Use OpenID Connect with the product's approved browser session model. Use authenticated server-sent events for live job progress where required. |
| Browser | React, strict TypeScript, Vite, React Router, Ant Design and its icons. Use Recharts for charts. RTK Query owns cacheable server metadata, Zustand owns shared transient UI state and React owns local edit buffers. Durable state belongs to Java. |
| Client boundary | Generate types with `openapi-typescript`. Centralize Fetch and stream handling in the API client. Validate incoming payloads with Zod. Exclude tokens, credentials and business rows from shared stores, logs and persistent browser storage. |
| Build | Maven installs pinned Node.js and npm with `frontend-maven-plugin`, runs `npm ci`, generates types, checks the contract, runs strict type checking and ESLint, tests and packages Vite assets. Ship the UI with Quarkus. No Node.js runtime in production. |
| Verification | JUnit and Quarkus tests, real databases and protocol fixtures, Vitest, React Testing Library, Java Playwright and axe-core. Verify desktop keyboard use and 200% zoom. Use no mocking framework. Require at least 80% branch coverage separately for frontend API and state code and retain stricter existing gates. |

Start qualification with Query Studio's Quarkus 4.0.1 BOM and the PeeGeeQ Cache frontend toolchain as reference points. Pin the same tested versions in each product's Maven configuration and npm lockfile. Compare resolved versions at release time. Record any exception with its reason, owner, evidence and review date. Preserve product-specific workflows, themes and provider contracts.

### Query Studio adoption

Keep the existing `qs-server`, `qs-api` and `qs-ui` split. The launcher in `qs-api` is the composition root. Keep OIDC browser and bearer identities, access checks, Calcite, the database adapters and both Access and Unify themes. Isolate CDI and adapter implementation details from the Java use cases.

The current browser uses native JavaScript modules and Node tests. In step 2 add the Maven-managed React build and typed client alongside the existing pages. Migrate the shared File menu first, then move the designer, result views and project workflows in steps 3–4. Give each migrated surface a single rendering owner. Keep existing entry URLs and allow a return to the previous bundle until both themes pass the packaged journeys.

Run the existing Node and coverage gates throughout migration. Add Vitest and component tests for migrated screens. Preserve the 100% line and within-line checks for both page trees and verify source maps before retiring any native module. Demonstrate New Query → Save → reopen after a lost reply and the four-row Seattle result through the Java facade, HTTP and both browser themes.

## What moves into Java

| Current responsibility | Target server behaviour | What stays in the browser |
| --- | --- | --- |
| `js/application/workspace.js`, session, suspension and documents | A workspace service owns active database, query and project, revisions, dirty flags, pending choices, save order, close, switch, recovery and the allowed actions for the current state. | Render the active state, prompts and available choices. Keep focus, unsent input and a leave warning while work is pending. |
| `js/editor`, SQL, projections and layout | Apply semantic edits including add source, join, filter, aggregate, parameter and SQL changes. Resolve AutoJoin, validation, SQL-only mode, field choices, persisted layout and canonical design in Java. | Track pointer movement, selection, scrolling, local text and visual placement. Submit a completed drop, resize or edit. |
| `js/application/preview.js`, example loading and runs | Generate table and example SQL, bind typed values, check grants, compile, read headings, enforce bounds, execute, cancel, format typed result metadata and audit outcomes. | Display parameters, progress, rows, truncation and errors. Keep explicit user-authored SQL as input. |
| `SavedQueriesResource`, library and `js/projects` | Own versioning, conflict checks, source resolution, drift, restore, project V1 parsing, validation, history, export and cleanup. Remove compiler and store calls from resources. | Choose files, stream bytes, request a name when prompted, show conflicts and initiate downloads. |
| Connections, recents and tours | Resolve permitted targets, sample availability, identity, duplicate detection, staged attempts, recent-item rules and isolated demo transitions. Restore the user's workspace on stop or failure. | Display authorised choices. Keep an opaque browser key for recent items, highlight tour controls and animate steps. |

Move HTTP statuses and response-specific records out of the current server application packages. Translate domain outcomes at the HTTP edge. Keep domain validation and authorisation inside the server even when called without HTTP.

### State and recovery

- **Durable data** belongs in the application database. Preserve the existing standalone library, project-scoped histories, logical query IDs, physical copy isolation, revisions and write receipts through Flyway V7. Separate user data from the read-only target databases.
- **Working state** belongs to a server workspace bound to a principal and an opaque workspace ID. Give each open copy independent state. Track the workspace revision separately from the saved query version and library revision. Persist acknowledged drafts needed for reconnect with an expiry policy. Exclude passwords, entered parameter values, live handles and result rows. Recheck access on resume and request reattachment of expired personal connections.
- **Portable projects** remain [`.qstudio` V1 files](projects.md). Keep connection references, settings, queries, versions and layouts together. Preserve the example [Northstar project](../../../samples/Northstar.qstudio). Never embed credentials, runtime tokens or write receipts. Save As creates a new document ID. Independent opens preserve logical references. Opening never executes saved SQL.
- **Local presentation** can respond immediately to typing and dragging. Submit related edits together on debounce, blur or gesture completion. Flush outstanding edits before Run, Save, Close or Switch. Keep unsent text on failure, identify unsynchronised work and offer retry. A reload can recover only acknowledged changes. Avoid requests per pointer move or keystroke.

## Java and HTTP contracts

Define the Java use case and its headless tests first. For example, `edit(actor, workspaceId, expectedRevision, commandId, edit)` accepts a typed edit such as `SetCriterion`. It returns a new workspace view, a decision request or a typed failure. A view contains the revision, active identities, editable values, diagnostics, allowed actions and change indicators. Use stable identifiers and field paths. The UI chooses wording and controls. Keep large catalogs and result sets out of edit responses.

The following routes are proposed under `/api/v1`. Freeze request, response and error examples in OpenAPI before wiring a screen. Version the HTTP contract independently of the project file format.

| API surface | Operation and observable result |
| --- | --- |
| `POST /workspaces`, `GET /workspaces/{id}` | Create or resume a scoped workspace and return its authoritative view. |
| `POST /workspaces/{id}/edits`, `POST /workspaces/{id}/commands` | Submit typed edits or actions such as New Query, Save Query, Switch or Close. Return the updated view or an expiring decision ID with legal choices. Submit the choice against that ID and revision. |
| `GET /connections`, `POST /workspaces/{id}/attempts`, `/attempts/{id}` | List permitted targets and recent entries. Prepare, upload, commit, cancel or look up a staged connection. Keep credentials out of URLs. |
| `/workspaces/{id}/projects`, `/workspaces/{id}/queries` | Stage project bytes, validate and open a copy, stream a consistent export, list queries and inspect versions. Send a single open intention even for a project containing many versions. |
| `/workspaces/{id}/catalog`, `/workspaces/{id}/compile`, `/workspaces/{id}/runs` | Browse metadata, compile for the selected dialect, start a bounded preview, obtain its result or cancel by run ID. Associate results with the originating target and revision. |
| `GET /operations/{id}` | Reconcile a lost acknowledgement with the recorded outcome for the authenticated owner. |

**Consistency rules**

1. Derive the actor from verified credentials. Treat all IDs as references requiring access checks. Validate input shape and size at the API. Revalidate business rules and grants in the server, including nested saved sources and every resumed operation.
2. Serialise mutations per workspace using an expected revision. Use a scoped operation ID for each logical write. Check for a matching receipt before checking revision on retry. Reject key reuse with different input. Commit durable writes and their receipts together. A stale command returns a conflict with recovery options. Preserve pending edits and reject older responses.
3. Distinguish normal prompts from failures. Use typed error bodies with a stable code, safe message, field diagnostics, retry guidance and correlation ID. Map malformed requests to 400, missing authentication to 401, forbidden operations to 403, stale revisions to 409, size limits to 413, invalid designs to 422 and saturation to 429 or 503. Test actual JSON, headers, timeouts and cancellation over HTTP.
4. On project import, send the selected document to the server for validation. Explain this transfer in Open Project because the current reader validates locally. Bound total upload size, chunk large documents, retain the 256 KiB limit per normalised version and exclude file contents from logs. Validate the whole document and its references before replacing work. Resolve outstanding edits and permissions, stage all connections, restore history into an isolated workspace and publish once. Preserve historical versions even if schemas have drifted. On failure release candidates and keep the original workspace. Reap abandoned files, drafts and attempts after expiry or restart.
5. For Save Project, request any missing query name, save the active query first and export a revision-consistent snapshot. Keep project changes distinct from query changes. A download response cannot prove that bytes reached disk. Confirm completion before allowing discard and never clear changes made after the exported revision.

## Implementation order

Follow this sequence. P0–P5 below are acceptance criteria referenced by the steps. Treat previously passing cases as regression tests. Each step ends with a working build and a reversible change.

| Step | Work in dependency order | First failing test and exit evidence |
| --- | --- | --- |
| 0 · Baseline | Complete P0. Inventory each existing action, current owner, HTTP exchange, stored data and target Java use case. Identify existing tests for both pages. | Reproduce the current Seattle and project journeys. Record current dependency violations and fail the build on new ones. |
| 1 · Separate builds | Introduce the Java facade. Move save and restore policy behind it. Move HTTP, DTOs and Quarkus bootstrap to `qs-api`, and static assets and browser tooling to `qs-ui`. Keep old routes working. | First prohibit `SavedQueriesResource` from calling the compiler or store directly. Run save, conflict and history tests without HTTP. Enforce the import rules, build the UI independently and load both pages from the packaged application. |
| 2 · First complete slice | Implement a scoped workspace, typed command results, API contract, client and a shared File menu. Deliver New Query → edit → Save Query → reopen against SQLite before expanding the command set. | Start with a headless test that saves exactly one version after a lost reply. Repeat over real HTTP and by clicking File menu items on both pages. A cancelled New preserves the previous draft. |
| 3 · Designer and execution | Transfer editor transitions, SQL round trips, validation, example and table preview generation, parameters, run, stop and result ownership. Remove corresponding browser processors as each action moves. | A Java-only Seattle test produces the four rows below on both engines. Add invalid SQL, rapid editing, late result and cancellation tests. Repeat through the browser using P3. |
| 4 · Projects and switching | Move the V1 codec, export, restore, staged targets, recents, dirty decisions and demo isolation to the server. Preserve existing project files and the standalone library. | Fail the last restore, race cancel against commit and lose a save reply. Reopen independent copies after restart. Pass the full P1 journey headlessly, through HTTP and on both pages. |
| 5 · Access and resilience | Complete P2 identity migration, permissions, quotas, expiry, audit and recovery. Carry existing access checks through every earlier slice. | Test two accounts, revoked access, saturation and restart with real storage. Rehearse migration from a restored V7 database before any production write. |
| 6 · UI qualification | Complete P3 across both themes. Retire migrated JavaScript rules and compatibility paths once usage and rollback evidence allow. | Run keyboard, screen reader, visual, latency and failure cases. A clean build proves the UI uses only the published contract. |
| 7 · Release | Package and rehearse P4, then perform P5. | Restore, roll back and repeat the saved-project and Seattle journeys before opening the pilot. Record a go or hold decision. |

**First end-to-end test.** Start with an authorised SQLite workspace. Choose New Query, add Customers.city, then choose Save Query. The server requests a name. Supply one and interrupt the response after the write commits. Retry with the same operation ID, then reopen from a fresh session. Assert one query with one version, the original connection, the selected field and a clean saved state. Repeat with a stale revision and verify that the server rejects the write and the UI keeps the draft.

**Cutover rule.** Move one operation end to end. Capture existing observable behaviour, port its semantic tests to Java, test the API, switch both pages and remove the old decision logic. Route legacy `/api` requests to the same Java use cases during migration. Keep one writer per operation. Pin active workspaces to a compatible contract, use additive migrations and retain the preceding compatible bundle until rollback is rehearsed. Never replay a write against two implementations.

**Architecture complete** means every supported workflow runs in Java without a browser, HTTP resources only translate the public contract, and either UI can be replaced without moving a business rule. **Production ready** additionally requires the access, usability, recovery and pilot evidence below.

### Implementation record · 21 December 2026

| Change | Failing test | Implementation and evidence |
| --- | --- | --- |
| Remove persistence and engine dependencies from HTTP handlers | `8117b62`, `5b29d92` | `c65a089` introduced [SavedQueries](../../../qs-server/src/main/java/com/unify/querystudio/server/application/queries/SavedQueries.java). [Headless tests](../../../qs-server/src/test/java/com/unify/querystudio/server/SavedQueriesHeadlessTest.java) use migrated PostgreSQL storage and a real SQLite target. |
| Split server, API and UI builds | `7bb0bff` | `77db38e` separated the artifacts. The [server rules](../../../qs-server/src/test/java/com/unify/querystudio/server/ServerArchitectureTest.java) and [API rules](../../../qs-api/src/test/java/com/unify/querystudio/server/ApiArchitectureTest.java) inspect the classpath and compiled references. |
| Verify the packaged File menu | Existing journey extended in `8fdac52` | [PackagedDesignerIT](../../../qs-api/src/test/java/com/unify/querystudio/server/browser/PackagedDesignerIT.java) signs into both pages, creates a query, adds Customers.city, saves through File, drops the response, reloads, reopens and counts versions. |
| Move status codes and Server-Timing formatting into the API | `271f117` | `4979311` uses application reasons, preview outcomes and elapsed nanoseconds in the server. |
| Recover committed saves across schema changes | `a83728c` | `2b4b9f2` checks permissions and scoped V7 receipts before recompiling. A changed request using an existing key returns a conflict. |

**Verification at `2b4b9f2`.** The initial smoke run at `3f89475` passed 18 Java and browser checks plus 245 Node tests. The split build passed 11 server tests, 116 API and architecture checks, 24 selected Chromium cases and 245 Node tests. A clean source copy built all reactor packages with tests skipped for that packaging pass. The resulting application then passed two packaged Chromium cases on localhost using disposable PostgreSQL, SQLite and the test identity provider. Inspection found 90 Java classes and seven migrations in the server jar, 26 HTTP classes in the API jar and 47 browser assets in the UI jar. The full Chromium coverage matrix and human release checks remain outstanding for this revision.

**Next implementation work** is step 2. Existing HTTP routes and project files remain supported. The current browser still owns draft state, name prompts, editor transitions, project import and switching. Move those decisions behind revisioned Java commands before retiring the existing client workflows. The packaged test exercises the current contract and remains a regression test during that migration. Production identity, retention, deployment and pilot decisions remain open.

## Product and release criteria

| Decision | Proposed starting position | Confirm by |
| --- | --- | --- |
| Product boundary | Query Studio produces validated dialect SQL and typed parameters. Preview is bounded and read-only. Unify owns operational runs. Exclude pipeline editing, scheduling, result-set exports, federation, DDL and data changes. | Product and Unify integration owner at P0 |
| Pages | Use `/unify.html` for the Unify walkthrough and retain `/` and `/index.html`. Same behavior, distinct visual treatments. Keep current routes and choose the entry link in deployment configuration. | Product at P0 |
| Access | Pilot with private saved queries on authorised connections. F8 sharing and finer table and column controls remain explicit work below. An audience that needs either must wait for that capability. | Product and data owners before P2 |
| Personal connections | Preserve opt-in roles. Pilot on one instance with private temporary uploads. Reserve the two Northstar IDs for disposable, explicitly configured samples. Never install samples as ordinary production data. | Operations and data owners before P2 |
| Operating envelope | Agree expected concurrent designers, target sizes, audit retention, staging data, recovery time and maximum tolerable data loss. Record measured limits and owners in the runbook. | Operations and DBA before P2 load tests |

### What governs the build

1. Use the [technical requirements F1–F8 and N1–N5](technical-design.md#requirements) and [architecture](../../images/architecture.png) for system responsibilities. Use the latest [UI checklist](ui-concept-specification.md#behaviour-checklist) and [Access reference](access-reference.md) for interactions. Record a proposed behavior change in the checklist before implementing it.
2. Use the [screen layout](../../images/ui-screen-layout.png) for the query window, the latest U10–U11 decisions for Unify styling, and the [illustrated UX review](../../archive/ux-review-2026-12-19.md) for defects to reproduce. Its screenshots capture the 19 December build. Recheck each issue on the current pages. Use the [original HTML mockup](../../../query-studio.html) for design intent only. The later single-window views supersede its stacked output layout. Preserve standard SQL and Calcite semantics.
3. The [demo coverage map](demo-coverage.md) assigns scenarios and browser-only cases. Keep private data, failure injection and destructive checks in isolated test fixtures. Update the map with every behavior change.

## P0 · Establish the baseline

- [ ] Build a clean checkout with JDK 25, Maven 3.9+, Docker and Node 22+. Use the [repository build instructions](../../../README.md#building-and-testing) and record revision, tool versions, test results, coverage and elapsed time. Investigate existing failures separately.
- [ ] Generate both SQLite files under [the project samples directory](../../../README.md#running-the-designer-locally). Check four tables, distinct upload identities and preservation of existing files. Prepare a disposable PostgreSQL target, a **separate** PostgreSQL application database and two identities with different roles.
- [ ] Capture start, Open, empty design, populated design, SQL, results, conflict, drift, switch and demo states on both pages. Start at 1440 × 900 and 1280 × 720. Repeat with keyboard and zoom. Include loading, denied, failed, empty and retry states in the checklist. Record the expected focus after each dialog.
- [ ] Inventory existing saved owners and versions, target roles, personal uploads, identity provider, production secrets provider and packaging environment. Resolve the scope decisions above. Assign a named owner to each open finding.

## P1 · Verify the complete database journey

Run these acceptance cases against every migrated workflow. Exercise the same controls on both pages. The related images show earlier designs and defects.

| Item and evidence | Implementation | Acceptance test to write first |
| --- | --- | --- |
| 1A · [Source selection](../../images/ux-open/02-open.png) · C1, C9, C20–C25 | Inside **Open database**, expose SQLite file, PostgreSQL and Demo databases as labelled choices when authorised. Put the two samples only in the demo choice. Show filename, optional display name, read-only copy and lifetime for SQLite. Use **Database name** in the PostgreSQL form. | With a fresh account, find the archive from the dialog without the file picker. Test personal-only, sample-only, both and neither. No shortcuts or Watch a demo on either landing screen. |
| 1B · [Current database](../../images/ux-open/23-same.png) · C11–C12, C26 | Put read-only current database context above **Queries in …** in File → Open, including a demo label when appropriate. Show original basename and upload time for copies, safe server label and database for PostgreSQL. Resolve duplicate display names and confirm an intentional rename. | Open two distinct files under the same label. Identify both from the list and the active database after switching. Reopening identical bytes preserves saved work. Changed bytes remain a separate snapshot. |
| 1C · [Unsaved work](../../images/ux-open/11-switch.png) · C13–C19, Q3 | Use one switch workflow for start, File, title bar, recent items and samples. Name the source, destination and query in the prompt. Make the effect of Save, Discard and Cancel explicit. | Cancel from a dirty design and unfinished SQL. Keep text, selection, search, results and connection count. Save writes to the original database. A failed save, conflict or bad destination keeps the original workspace. |
| 1D · [Upload cancellation](../../images/ux-open/12-cancel.png) · C14–C15, C19–C23 | Implement the pending-connection contract below. Keep Cancel and Escape available during upload, validation and opening. Show progress, then an actionable retry on failure. Clear passwords. | Hold each request, cancel, start a second attempt and release the first. Only the second may open. A canceled creation consumes no connection slot. Verify temporary file and pool cleanup. |
| 1E · [Returning to work](../../images/ux-open/17-recent.png) · C3–C4, C26, Q1–Q15 | Keep last ten successful manual opens per account and browser, newest first. Exclude reserved samples, auto-open and tours. Distinguish **Clear history** from **Forget**. Make the most recent saved query easy to reopen without replacing a new design. | Close, reload, change account, revoke access, restart and reconnect. Only authorised entries appear. Clearing history leaves connections and queries. Forget removes the personal copy. The same file can recover its saved work. |
| 1F · [First Run](../../images/ux-open/22-empty.png) · V1, G1, R1, S6 | Guide users from adding a table to adding a field. Show Ready to run only after validation. Keep the editable view visible on local errors. Reveal a newly added card. Correct the quick guide for selecting, opening, dragging and adding tables. | Run on an empty design, add Customers, double-click city and run again. The grid stays reachable without a manual view switch. Preview returns 12 rows. Preserve the SQL-only route and keyboard shortcuts. |
| 1G · [Demo exit](../../images/ux-open/27-demo-overlap.png) · D1–D22 | Add a direct action for one scenario while preserving Run all. Close the idle chooser on Escape and File → Close. Keep Stop and restore behavior for active tours. | Run only **Switch databases and keep your edits**. Test two samples, one and none. Close with the chooser expanded and minimised. The start screen is clear, focus is restored, personal connections and user queries are unchanged. |

### Switch and upload contract

Preserve the existing personal connection protocol behind the Java workspace service. Use the same chooser and typed client on both pages. Lock the current request and response examples into compatibility tests before changing endpoints.

1. **Choose the destination.** Submit the intent to Java. Resolve outstanding SQL, query and project decisions in that order before sending a new database file or credentials. A successful Save is durable even if switching later fails. Discard takes effect only after the replacement workspace is ready.
2. **Prepare privately.** For new personal connections, stage chunks or PostgreSQL validation under an expiring opaque attempt ID bound to the signed-in owner. Keep the 64 MiB file cap, 192 KiB chunks and 256 KiB request limit. Bound total staged bytes and attempts. Return safe display metadata and enough information to resolve an existing connection without overwriting it.
3. **Read and commit.** Validate the candidate catalog and permitted query list before publishing a replacement. Existing authorised connections skip staging. On the server make commit and cancel mutually exclusive and idempotent. Handle a lost commit response by looking up the attempt outcome. Keep the old connection usable until commit. Publish the new server workspace and recent history exactly once. Apply its returned view only to the current attempt.
4. **Cancel or expire.** Abort client requests, release staged resources on the server, expire abandoned attempts and ignore late browser responses. If commit wins the race, show the actual outcome. Do not report a successful cancellation after publication. Verify cleanup on process restart and invalid uploads.

The [modularisation qualification record](modularisation-tasks.md#qualification-evidence) covers the automated two-page journey and records the separate release checks that remain.

**P1 witness test.** Recreate the [layout example](../../images/ui-screen-layout.png) using Customers joined to Orders on customer_id. Show name, city, order_date and total, enable Totals with Group By on those columns and enter `'Seattle'` in city. Compare the four tuples below without relying on row order, preserving duplicate counts, using the [Northstar fixture](../../../qs-testkit/src/main/resources/testkit/northstar.json). Also compare the generated SQL result against an independent reference query on each dialect.

| Name | City | Order date | Total |
| --- | --- | --- | ---: |
| Amelia Chen | Seattle | 2026-10-03 | 248 |
| Amelia Chen | Seattle | 2026-10-18 | 69 |
| Mia Johnson | Seattle | 2026-10-25 | 218 |
| Mia Johnson | Seattle | 2026-11-12 | 199 |

Save as **Seattle orders**, edit, cancel a switch, then save and switch. The archive must open without the original query in its list. Return to the original, reopen the saved version and verify layout, criteria and results. Repeat by browsing both actual SQLite files. An uploaded file is a personal connection even if its filename happens to be Northstar.

## P2 · Qualify multi-user access

Use the [archived review’s open findings](../../archive/security-review.md#open-to-settle-before-other-users) as a tracking list. Recheck each against current code, including personal connections added after the review. Close each with a test, deployment evidence or an explicit restriction on who may use the release.

| Work | Implementation boundary | Evidence required before pilot |
| --- | --- | --- |
| Identity and ownership | Validate intended audiences and stable subjects for browser and bearer identities in `qs-api`. Resolve ownership and grants in `qs-server`. Use a consistent owner key across queries, versions, audit, cancellation, personal connections and browser history. Scope automatic reopen, preferences and parameter state by account. | Wrong-audience requests fail. Browser and API agree on ownership. A renamed account keeps its queries. A reused display name and a second login in the same browser inherit nothing. |
| Existing data | Rehearse a forward Flyway migration after V7 against a restored application database. Map historical owners to verified identities. Preserve prior audit attribution. Personal connection IDs depend on the owner and target, so support verified relinking on reconnect. | Compare owner, query, version and audit counts before and after. Quarantine ambiguous mappings for manual resolution. Confirm that a reconnect resolves the original queries only for their owner. |
| Permissions and secrets | Recheck grants on list, history, open, nested saved sources, catalog, compile, preview, headings and cancel. Protect cookie mutations, isolate dev sign-in, require production credentials and separate configured secrets from JDBC URLs. Use approved PostgreSQL targets and read-only database roles. | Test revoked access, use-only and run roles, another account, missing secrets and disabled personal roles. Verify UI, API, logs and browser storage contain no credentials. Verify deployed target permissions with the DBA. |
| Fair use and failure handling | Limit per-user previews, heading reads, request rate, design complexity and upload resources. Reserve catalog capacity. Preserve server caps and cancellation. Map database errors to safe messages and correlate support details with a request ID. | Concurrent previews by one account leave another able to browse and compile. Test saturation, timeout, early cancel, retry and cleanup. No abandoned statement, connection slot or file. |
| Audit and operations | Exercise `AuditLog`, `RunsResource` and `DesignResource` for preview and heading outcomes. Decide retention, audit store access, treatment of SQL literals and behavior when audit writes fail. | Check success, refusal, invalid input, timeout, failure, cancellation and unavailable targets where applicable. Reconcile attempts to records without logging passwords or parameter values. |

**Revocation.** The current owner can still list and export history after losing target access. Before pilot, agree the policy with the data owner. Default to withholding history and export for revoked targets, including multi-target projects. Test direct calls, previously open tabs and cached recent entries. Keep stored history intact for authorised recovery.

**F8 completion and fine-grained access.** Private ownership is the initial pilot boundary. For audiences requiring restricted objects, implement policy-aware catalog discovery and server validation for tables and columns, including wildcards, joins, saved sources and drift. For sharing, define owner, reader and editor rights, version visibility, revocation and conflict rules. Add grants through Flyway, enforce them in query and history services, then build Share and revoke controls. Sharing a query must never grant access to its database or personal credentials. Test two users with different grants before enabling this capability. Record any agreed deferral in the release manifest. Do not mark F8 complete while sharing is excluded.

## P3 · Verify the rest of the designer against the designs

This is the regression matrix for existing features. For any gap, add a failing example and implement it in the indicated component. Run the Access-style page at `/` and `/index.html` and the Unify-style page at `/unify.html`. Exercise SQLite and PostgreSQL for shared behaviors. Use dedicated profiles for permissions, uploads and switching between targets.

| Requirement and checklist | Product evidence | Primary checks |
| --- | --- | --- |
| F1–F2, C, L, U10–U11 | Authorised startup, schema search, lazy catalog, table tabs, ribbon, File and focus match the current layout. | Connecting, ChoosingADatabase, NewConnection, Layout and UnifyStyle browser suites |
| F3–F5, V, G, M | AutoJoin and outer joins, duplicate sources, aliases, field selection, criteria rows, expressions, totals, Top Values, properties, parameters and crosstabs retain meaning after edits. | Canvas, Grid and Menu suites, `DesignRoundTripProperties`, `DesignMeaningProperties` |
| F6, S, N2 | Round-trip representable SQL without losing joins or filters. Keep valid unrepresentable SQL editable in SQL view. Keep invalid drafts recoverable. Verify dialect SQL and bind order. | `GridSqlTest`, `SharedSuiteTest`, golden SQL diffs and real result comparisons |
| F7, R, N3–N4 | Preview matches the design, uses typed parameters, handles nulls, precision and binary values, reports truncation, and stops on cancellation or timeout. Preview limits stay out of delivered SQL. | Output, RunBounds, RunsResource, SavedQueryRuns and AuditLog suites |
| F8, Q, N1 | Save, reopen, rename, delete, dependency tracking, optimistic conflict and schema drift preserve historical versions and ownership. Sharing has the separate gate above. | Saving, SavedQueries, SavedQuerySources, DriftCheck and Permissions suites |
| K, L, M, D | Keyboard-only and pointer workflows, zoom, high contrast, dialog focus and demo isolation on both visual treatments. | Keyboard, Layout, Demo and DemoSafety suites plus manual evidence |
| N5 | Warm median below 200 ms for typical design-to-SQL requests on SQLite and PostgreSQL and the large-catalog cases. Record end-to-end typing latency and tail latency separately. | `ResponsivenessTest` with the 1,000-table fixture and P2 load report |

**File menu behaviour.** Exercise actual clicks and keyboard shortcuts. New Query produces an empty design on the current target after any required decision. New Project starts an independent document. Save Query prompts for a missing name, records a version on the original connection and visibly confirms it. Save Project downloads the whole document. Save As preserves the previous copy. Make disabled actions explain their prerequisites. Verify the result by reopening the saved item, checking its contents and counting versions. Check separate recent database and project entries and show recovery instructions when a file must be selected again.

**Interaction quality.** Agree the supported browser and operating system matrix at P0. Check the signed-in, empty, loading, offline, expired, permission-denied, validation, conflict and retry states for every primary action. Restore focus after dismissal, announce status changes, preserve unsent text on transient errors and prevent double submission. Compare both themes against approved screenshots at desktop size and zoom. Measure input responsiveness separately from server latency.

**Manual checks.** Finish the [accessibility audit follow-up](../../archive/accessibility-audit.md#still-to-check-by-hand) with a screen reader, Windows contrast themes, text spacing, dialog focus and announced field errors. Include keyboard-only joining, editing, switching, conflict resolution and recovery from an invalid query. Retain the 320-pixel reflow checks for the relevant forms. Run the real Windows file chooser and a PostgreSQL login against a staging target. Record browser, viewport, zoom, input method, screenshots and unresolved defects.

**SQL handoff.** Verify a saved version recompiles to the expected parameterised target SQL, ordered bind metadata and target dialect. Recheck dynamic crosstab headings against the catalog and data at compile time. Agree a versioned example with the Unify consumer before promising integration. Keep canonical SQL, generated SQL and the limited preview distinct. Any new transport or publishing endpoint needs a separate contract.

## P4 · Package and rehearse the release

- [ ] **Continuous integration.** From a clean workspace run the full reactor, unit tests and browser checks below. Archive test and coverage reports, golden SQL changes, visual comparisons and the exact source revision. Build the Quarkus application once and promote the same versioned artifact through staging and production.
- [ ] **Deployment.** Supply a production configuration example without secrets, including HTTPS, identity provider, application database, permitted targets, limits and audit policy. Check that test-only database cleaning, dev sign-in and loopback exceptions are absent. Add readiness checks for required services and separate diagnostics for optional targets.
- [ ] **Runtime state.** Personal pools, temporary files, pending opens and live cancellation handles belong to the serving process. For the proposed single-instance pilot, verify restart and recovery messages. Before adding replicas, prove request routing for each operation, global quotas, failover, orphan cleanup and cross-instance cancellation. Affinity alone does not recover a lost process.
- [ ] **Observability.** Track open and compile latency, preview outcomes, refusals, pool wait, active uploads, temporary disk usage, audit failures and connection expiry. Assign alert owners and test each operator action with a controlled staging failure.
- [ ] **Recovery.** Back up the application database, restore to a separate environment, apply migrations and compare ownership and version histories. Rehearse rollback to the previous compatible artifact. If a migration prevents rollback, stop writes and rehearse a forward repair or controlled restore with post-backup changes reconciled. Record recovery time and data loss against P0 objectives.

### Build and evidence rules

Follow the [test-first delivery rules](technical-design.md#delivery-plan) for every change including configuration. Reproduce the failure, commit the failing test, make the smallest change, then refactor with the suite green. Use real JDBC drivers, generated SQLite files, PostgreSQL containers, protocol fixtures and the existing browser harness. No mocking frameworks. Retain semantic regression cases in Java when deleting browser rules. Keep browser tests for visible results, client wiring and recovery. Verify the generated client against the running API and reject incompatible contract changes within a major version.

Run in a disposable clean CI checkout. The reactor tests `qs-server` without a web runtime, runs Node tests in `qs-ui` and exercises HTTP and Chromium in `qs-api`. Test the packaged application separately with the same artifacts.

```sh
mvn install "-Dui.js-coverage=target/js-coverage"
mvn -pl qs-api surefire:test "-Dtest=PackagedDesignerIT"
cd qs-ui
npm run browser-coverage
```

Require every applicable test to pass and 100% line and within-line JavaScript coverage for both page trees. Record omissions explicitly. Retain one evidence row per work item with checklist ID, failing test revision, implementation revision, environment, report link, reviewer and disposition.

## P5 · Pilot and rollout decision

1. **Staging review.** Give a new designer the Seattle task without naming the controls. Observe discovery, correction of a premature Run, save, switch, return and recovery after an expired upload. Repeat with a keyboard user and a restricted account. Record completion, assistance and wrong-database actions.
2. **Restricted pilot.** Enable the agreed users and least-privileged targets only. Compare user-reported issues, latency, capacity and audit completeness with staging. Verify support can diagnose a failed open and recover a saved query without personal credentials.
3. **Release decision.** Product confirms the shipped scope and deferred capabilities. Engineering confirms test evidence, identity migration and access isolation. Operations confirms capacity, recovery rehearsal and rollback owner. Hold rollout for wrong-database results, lost edits, unauthorised access, missing required audit records, blocked core keyboard paths or failed recovery.
4. **Expand or roll back.** Increase access in cohorts after each review. On a stop condition, pause expansion, restrict the affected feature or targets, preserve evidence and invoke the rehearsed recovery path. Recheck saved versions, permissions and the Seattle journey before resuming.
