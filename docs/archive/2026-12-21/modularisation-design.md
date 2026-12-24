# Query Studio modular design

Implementation reference · 20 December 2026 · [Review](modularisation-review.md) · [Implementation tasks](modularisation-tasks.md) · [Project format](projects.md)

**Historical scope.** This records M00–M19. The [production implementation plan](production-implementation-plan.md#implementation-order) now governs module boundaries and the transfer of browser workflows into Java. Use the [current build instructions](../../../README.md#building-and-testing) for the split artifacts.

## Decision

**A UI component receives display data and reports user intent.** It may draw a join, highlight a cell, announce an error and restore focus. It cannot choose a database, decide whether to discard changes, construct a query, start a request or mark a project saved. A workflow must be runnable from Node with no page. A component must be renderable from an example model with no account, storage or database.

Keep the two visual treatments, the existing URLs, native ES modules, Java 25, Quarkus in `qs-server`, plain JDBC and the existing compiler modules. Introduce a shared implementation in place. No new frontend framework, generated copy of the designer, standalone state library or additional service is required.

The [technical design](technical-design.md) governs SQL semantics. [Project storage](projects.md) extends the earlier server-library model. A standalone library remains server-owned. A portable project holds a snapshot of its queries and connection references. Each open project has a separate server working copy. Sharing, server-side project hosting, editing database contents and changing the file format are outside this phase.

## Dependency direction

```mermaid
flowchart TB
    Pages["Access and Unify entry modules"] --> Boot["Composition root"]
    Boot --> UI["Presentation components"]
    Boot --> App["Application workflows"]
    Boot --> Map["Read models and presenters"]
    Boot --> IO["HTTP, files, storage and clock adapters"]
    UI --> Contract["Display models, intents and prompt answers"]
    Map --> Contract
    Map --> Read["Read-only application projections"]
    App --> Read
    App --> Rules["Editor, library and project rules"]
    App --> Ports["Application ports"]
    IO --> Ports
    IO --> API["Quarkus HTTP adapters"]
    API --> Services["Server use cases"]
    Services --> Core["Catalog, Calcite design and compiler, dialects, execution"]
    Services --> SP["Server ports"]
    JDBC["JDBC, pools, identity and audit adapters"] --> SP
```

Arrows represent source dependencies or implemented contracts. The boot module wires runtime instances. Components receive an injected `emit` function. The application publishes plain snapshots. Presenters map snapshots to display models. Only the composition root connects them. Ports describe the operations a workflow needs, with small plain objects and promises.

## Browser layout

Both page entries import [the composition root](../../../qs-ui/src/main/resources/META-INF/resources/js/bootstrap.js). It creates a session, browser adapters and the [workspace](../../../qs-ui/src/main/resources/META-INF/resources/js/application/workspace.js). The [workbench](../../../qs-ui/src/main/resources/META-INF/resources/js/ui/workbench.js) binds the shared controls, renders frozen snapshots and sends intents. Only the workspace receives the service ports. The session, editor and workflows can run without a page.

Paths under [the web root](../../../qs-ui/src/main/resources/META-INF/resources) define the following boundaries. Keep related files together until a second consumer or distinct responsibility justifies another module.

```text
index.html                      Access shell
unify.html                      Unify shell
unify/js/main.js                compatibility entry for Unify
js/main.js                      compatibility entry for Access
js/bootstrap.js                 build one session, bind a shell, dispose it
js/contracts/                   intent names, prompt answers, display model shapes
js/editor/                      document edits, selection rules, layout, criteria identity
js/projects/                    version 1 codec, connection references, safe settings
js/application/
  session.js                    state transitions, ownership and operation lifecycle
  workspace.js                  route intents, own the active document and publish frozen snapshots
  suspension.js                 suspend, settle writes and remove demo-owned IDs
  connections.js                boot, choose, switch, reconnect, forget
  library.js                    save, open, versions, rename, delete, conflict
  documents.js                  create, open, download, copy, close projects
  sql.js                        draft, parse, hydrate, compile, import and export
  preview.js                    parameter sequence, preview, retry, cancel and table tabs
  projections/                  read-only derived data and command decisions
js/adapters/                    HTTP, JSON mapping, preferences, IndexedDB, browser files
js/presenters/                  display models, labels, diagnostics and formatting
js/ui/                          component DOM, input, focus, keyboard and geometry
js/tour/                        panel, control driver, scenarios and session coordinator
css/designer.css                common structure and states
css/access.css, css/unify.css   theme tokens and branded rules
css/projects.css                common project controls
```

| Importer | May depend on | Prohibited |
| --- | --- | --- |
| `contracts` | Plain data definitions, JSDoc and identifiers | Runtime services, browser globals, mutable singletons |
| `editor`, `projects` | Pure data helpers and value types | DOM, fetch, storage, clock, controllers and each other's mutable state |
| `application` | Edit and file rules, contracts, own projections and port definitions | DOM types, CSS selectors, framework APIs, browser globals and concrete adapters |
| `adapters` | Port definitions, codecs, platform libraries | Component imports, command routing, setting dirty flags, showing errors |
| `presenters` | Contracts, read-only projections and formatting helpers | Side effects, API calls, document mutation or deciding eligibility |
| `ui` | Contracts and other presentation helpers | Store, models, presenters, ports, adapters, server payloads, SQL construction and persistent storage |
| `tour` | A control driver and injected session boundary | Production state imports, library scans by name or bypassing controls |
| Entries and bootstrap | Factories and lifecycle binding | Application policy, per-command branches, storage keys or query state |

Split tour internals too. Only the panel and control driver can use the DOM. Only the coordinator can request session suspension. The application and designer components never import scenarios. Keep the existing `QueryStudioDemo` façade at the page boundary.

### Interfaces at the boundary

These internal contracts use small injected objects. The [workspace tests](../../../qs-ui/src/test/js/workspace.test.js) exercise them without a browser.

| Consumer | Operations | Completion contract |
| --- | --- | --- |
| Bootstrap | `createSession()`, `createWorkspace(session, services, screen)`, `dispatch({type,args})`, `dispose()` | Session operations share a pending result for duplicate keys. Disposal invalidates operations and releases listeners |
| Connections | `connections()`, `catalog(id)`, `sqlite(...)`, `postgres(...)`, `forget(id)` | Safe target descriptors and typed results. Staged registrations support commit, abort and outcome lookup |
| Library | `createLibrary(session, server, uuid)` and the scoped HTTP adapter exposing list, read, versions, create, update, delete, restore and release | A scope-bound instance. Return the acknowledged ID and version or a conflict carrying the current version. Release requires a project workspace |
| SQL synchronization | `parse(sql, live, target)`, `compile()`, `add(request, commit)` | Preserve design, canonical SQL, target SQL, diagnostic ranges and revision when available. Separate invalid input from unavailable service |
| Preview | `query(request, ask, started)`, `table(parts)`, `cancel()` | Correlated typed columns and rows, truncation, elapsed time or explicit failure category. Cancel acknowledgement and run completion are distinct |
| File and history | `readText(fileRef)`, `download(name, text, type)`, `recentProjects(scope, file)` | Read failure, requested handoff and recent-storage failure have separate outcomes. History cannot access a different scope through document data |
| Timing and identity | `schedule(fn, ms)`, `cancel(handle)`, `uuid()` | Opaque handles and per-operation identifiers. Tests can control timing without a browser |

**Example timeline.** An editor saves edit 12 of query A from server version 3. The user makes edit 13 while the write is in flight. On success, A's base version becomes 4 and its saved edit becomes 12. Edit 13 remains dirty. A waiting project save must include edit 13 or pause and ask. If B is now displayed, A's acknowledgement can update A's library entry and cannot write into B's editor.

## Component contract

Each component mounts under a supplied root, accepts `update(model)` and releases listeners, measurements, pointer capture and pending UI work on `dispose()`. Render is repeatable. When an input is being edited, patch only the affected nodes and preserve native selection, composition, undo and focus. Avoid a full grid rebuild on each keystroke.

Example of the complete information a connection row needs and the intent the row emits.

```js
// Display data built before rendering
const row = {
  key: 'connection-17',
  title: 'Reporting',
  subtitle: 'PostgreSQL',
  current: false,
  openEnabled: true,
  forgetVisible: true,
  forgetEnabled: true
}

emit({type: 'connection.openRequested', key: row.key})
```

The key is opaque. The component does not infer permissions from `personal`, an ID prefix, a role or a display name. The application rechecks command eligibility when handling the intent. The server authorizes each operation independently.

| Component | Receives | Emits | Owns locally |
| --- | --- | --- | --- |
| Start, File, title and ribbon | Visible commands with label, enabled flag, reason, current project and change indicators | Command identifier and optional mode or key | Menu movement, focus trap, expanded controls |
| Database chooser | Ordered groups, allowed types, pending status, safe errors | Choose, submit, cancel, forget, clear history | Native input, password visibility, picker gesture |
| Navigation and document tabs | Filtered and sorted rows, current item, tab descriptors | Search, open, drag source, rename, close | Scroll, text caret, drag image |
| Canvas | Card and connector models, selected IDs, relationship marks | Move committed, join requested, source removed | Pointer tracking, SVG paths, transient drag position |
| Grid, properties, builder | Prepared cells, permitted choices, field lists, diagnostics | Field edited, sort changed, width committed, expression accepted | Measurement, caret, focus, overtype and composition |
| SQL editor | Draft text, synchronized revision, token spans, diagnostics | Draft changed, apply, import, copy, export | Selection, scroll synchronization, syntax styling |
| Datasheet | Typed display cells, column descriptors, truncation and run state | Run, cancel, resize, hide, reveal | Windowing, temporary widths and focus |
| Dialog host and status | Prompt ID, fields, actions, progress and message | Answer or dismiss with prompt ID | Accessible labels, focus restoration, live regions |
| Tour panel | Scenario list, active step, progress and checks | Start, pause, stop, close | Overlay and pointer animation |

Browser constraints still apply. Read file selections in the input event. Hand off an opaque file reference to the browser adapter. Keep passwords in the form until explicit submit, pass them once by a private submit callback, clear immediately and never include them in the event log, model, replay, file or history. A workflow needing a later submission requests fresh input. Clipboard and download adapters report platform outcomes. A component can focus a field or select text on instruction without owning the decision to prompt.

### Who decides what to display

1. Application selectors derive allowed operations, sample eligibility, visible saved queries, recent ordering, totals and field choices from current state. The current query is excluded from source picks. A configured sample appears only through the authorized chooser.
2. Presenters turn those decisions into rows, localized labels, disabled explanations, icons, visual diagnostic ranges and accessibility text. The UI encodes untrusted text at the rendering boundary.
3. The UI emits an intent. An input handler can normalize a keystroke to a command. It cannot read a CSS class, visible label or DOM collection to determine the current document, query version or validity.
4. The coordinator handles the command against current state. Rendering a new model never triggers another domain action. A declined prompt returns focus without replaying a click.

## State and operations

Instantiate one session per page. Apply edits through a single transition entry point per state owner. Existing mutating design helpers may operate on a private draft during extraction. Never expose that draft or a live collection to a renderer. Publish immutable snapshots of changed slices. Keep large result rows shared by reference while unchanged.

| Owner | Authoritative state | Invariant |
| --- | --- | --- |
| Session | Account history scope, active workspace, visit ID, permissions snapshot, operation and prompt IDs | Switching back to the same connection creates a new visit. A file never supplies the authenticated owner or live workspace token |
| Document | Standalone or project mode, document ID, settings, connection references, active target, change and snapshot counters | Save As forks the document ID. Independent opens use fresh workspaces and preserve logical query IDs |
| Editor | Query identity, base version, semantic design, saved layout, metadata, SQL draft, edit and semantic revisions | Content, metadata and persisted layout affect query dirty state. Only semantic changes invalidate compilation. A raw draft can be unresolved |
| SQL synchronization | Applied draft revision, scheduled work, current compilation, diagnostics and source metadata | Only results for the active editor and semantic revision can become current |
| Library | Scoped summaries, version lists, pending saves, conflict details | A save acknowledgement applies to its captured ID and base version. It cannot clear later changes |
| Preview | Run ID, query revision, parameter prompts, returned rows, table preview tabs | A stale run cannot overwrite the current result. Cache row data, never rendered HTML |
| Presentation | Active focus, scroll, open menus, pointer state, selection geometry and temporary sizing | Persist only committed layout edits through the editor and device preferences through their port |

**Change accounting.** Track a query edit sequence and its last acknowledged sequence. A successful query save advances the project change sequence. Project settings, active connection changes, additions, renames and deletions also advance it. A successful snapshot handoff records only the captured sequence. Never clear the query flag just because a project file was chosen. Expose query changes, project changes and unresolved SQL separately. Keep navigation preferences out of project history.

**Operation ownership.** Capture the workspace, visit, editor instance, relevant revision and request ID at dispatch. Use the smallest applicable set. For example, a catalog read needs the visit and request, while a parse additionally needs the editor and draft revision. Invalidate on intent, before the debounce expires. Check ownership after every asynchronous boundary and before committing. Abort obsolete reads when supported. Ignore stale completions even when abort fails. Serialize writes per document, settle them before replacement and reconcile an uncertain server result before retry. Never infer rollback from a cancelled HTTP request.

**Prompt ownership.** Return one final outcome per user action, such as `completed`, `cancelled`, `rejected` or `failed`. An intermediate `awaitingAnswer` carries a prompt ID, allowed actions and a continuation held by the application. The dialog sends data only. Escape, window close and Cancel settle exactly once. Late answers for replaced prompts have no effect. No business callback is embedded in rendered markup.

## Required workflows

### File, query and shortcut routing

| Entry | Application intent | Required result |
| --- | --- | --- |
| New project at startup or in File | `project.create` | Name a new empty project. Choose the first target at startup or reuse the active target with an empty project library |
| Open project or recent project | `project.open` | Decode the chosen file or browser snapshot and prepare an independent workspace |
| File Save project or Ctrl+S in a project | `project.save` | Resolve a pending query first, then capture settings, connections, queries and all versions |
| File Save project outside a project | `project.createFromLibrary` | Name a new project and copy only the active database's library. Preserve the originals |
| Save project as | `project.saveAs` | Give the snapshot a new document ID and name. Later edits must leave the previous saved snapshot intact |
| Close project or close database | `session.close` with explicit scope | Resolve pending work, detach the correct workspace and return to the start screen |
| File New query or direct design command | `query.create` with `choose` or `design` | Preserve the explicit SQL/design chooser and the direct design shortcut |
| Save query, quick save or Ctrl+S outside a project | `query.save` | Validate, name if needed, save one version and stay in the appropriate view. Empty and invalid cases offer actionable recovery |

### Leaving or replacing work

```mermaid
flowchart LR
    Choose[Choose destination] --> Resolve[Resolve pending work]
    Resolve -->|Cancel| Keep[Keep current session]
    Resolve -->|Save succeeded or discard pending| Prepare[Prepare candidate]
    Prepare --> Read[Check catalog and library]
    Read -->|Current and ready| Commit[Commit candidate]
    Commit --> Release[Release prior workspace]
    Prepare -->|Failed or cancelled| Drop[Release candidate]
    Read -->|Failed or superseded| Drop
    Drop --> Keep
```

Decode and validate a local project before prompting. Resolve SQL edits, then query changes, then project changes. A successful explicit save remains saved if the destination fails. Discard is provisional until commit. No personal upload or credential submission precedes the decision. Prepare targets and replay history using an isolated workspace. Commit once, with no intermediate publication of the candidate. On failure keep the previous query, selection, preview, options and connection. The [P1 protocol](production-implementation-plan.md#switch-and-upload-contract) supplies server-side staging, expiry, cancellation and outcome lookup. Until that protocol exists, document the current registration side effect and keep it separate from the structural extraction.

### Project files and saved versions

* Keep the [v1 file](../../../samples/Northstar.qstudio) and existing standalone storage readable. Validate and reconstruct an allowlisted document, including nested arrays, version order, timestamps, references, safe layout values, connection identities and declared parameter types. Resolve missing legacy fields through a documented compatibility fixture or reject before side effects. Never execute imported SQL during restore.
* Resolve configured IDs under current permissions. Reconnect personal targets explicitly and verify identity before publishing. Keep database contents, actual parameter values and credentials out of the file. Reapply target access and ownership at the server.
* Preserve logical UUIDs in SQL and saved-source references. The physical database key belongs to the repository. Restore versions in order. Keep previous timestamps and the documented importer attribution. Never reuse a workspace from the file.
* Keep the v1 network protocol initially. Preflight each serialized restore request against the configured body limit, including metadata. A file that cannot be reopened needs an actionable error before declaring success. Test a changed library during capture. Consistent server export and bulk import, if required, need separately versioned API work.
* Treat a browser snapshot, request to download a file and confirmed durable write as different facts. Existing downloads support only the second fact. Show what happened and retain recovery data when possible. Do not discard the active workspace after a failed handoff. Report cleanup failures separately.
* Keep the recent list scoped by account and origin, newest first, ten entries. Preserve the difference between clearing history, forgetting a registered target and deleting a query. A disabled IndexedDB must not prevent a download. Treat a missing account scope as unavailable history.

### Editing, SQL and preview

* Keep UI syntax such as an Access field alias in the editor model. Actual SQL parsing, canonicalization, source resolution, join semantics, validation, parameter inference, crosstab expansion and dialect SQL stay in Java. Preserve column-ID remapping, criteria rows, aliases and declarations when reconstructing a design.
* Retain the edit-time revision increment and 120 ms compile debounce. Explicit Apply, Run, Save and Export await the relevant draft and compile result. A valid SQL-only query stays editable. A 422 response may still contain a recoverable design and cell diagnostics. A transport failure cannot be treated as an empty schema.
* The application requests preview with canonical SQL or the supported saved-query reference. The SQL-only path passes through server validation. Copy and export use the target SQL where available. Table preview takes qualified identifier segments. Isolate the existing quoted request mapping in one adapter during migration. Any new table-preview endpoint goes through the same compiler and authorization path.
* Ask parameters in order. Keep Cancel, NULL and a literal value distinct. Use the structured `parameter` field to reprompt only the invalid parameter. Keep entered values out of persistent documents. Key any session recall by account, project, connection and query or keep it ephemeral when identity is unavailable.
* Use the existing 100-row client preview request, report actual truncation and honor server limits. Preserve run IDs, owner cancellation and view changes while running. A stale response may finish on the server without publishing rows to another design.

### Tour isolation

Suspend a session as data. The UI may retain its own focus and scroll snapshot and restore it independently. The coordinator waits for outstanding ownership-sensitive actions, starts a sample-only session with separate ports and restores the original without rereading the catalog. Keep the overlay and control driver operating real buttons, keyboard and pointer events. Disable personal submission, browser recents and user preference writes for the tour. Drain in-flight saves before cleanup. Delete only IDs returned to that tour. Reconcile an interrupted create with its scoped write receipt. Report failed deletes. If both the write and receipt responses are unavailable, ownership remains uncertain and deletion by name is unsafe.

## Server structure

Use packages within `qs-server` first. Keep external paths, JSON, authorization, HTTP statuses and migration history stable while extracting. Library modules remain independent of Quarkus.

| Package | Responsibility | Boundary |
| --- | --- | --- |
| `http` | Existing REST resources, request validation, trusted principal resolution, workspace header parsing, DTO and status mapping | Map once to explicit commands and `RequestScope`. No pool ownership, version loops or compilation pipelines |
| `application.library` | Query CRUD, conflicts, restore, drift, saved-source lookup and workspace release | Plain query records and repository port. Always pass authenticated owner and workspace, including lazy lookups |
| `application.connections` | Use/run capability checks, personal identity, validation, staging, commit and cancellation | Use a target registry and independent pool factory. Separate configured target policy from temporary upload ownership |
| `application.design` | Catalog, compile, parse, source changes, diagnostic mapping and heading coordination | Call existing Java modules. Preserve revision echo, timing data, lazy fields and recoverable designs |
| `application.execution` | Shared execution and audit ports | Both headings and previews depend on these interfaces. JDBC adapters implement them. |
| `application.preview` | Run authorization, preview and heading policies, bounds, owner-scoped run registry, cancellation and audit outcomes | Delegate to `qs-execution`. Preserve distinct run and heading limits and event types |
| `infrastructure` | JDBC repository, transaction boundaries, catalog provider, target pools, personal files, JDBC execution and audit sink | Implement ports. No resource-nested record types, HTTP exceptions or request lookups inside SQL binding |

Use `RequestScope(owner, workspace)` as a value, distinct from CDI scope. Construct it from the signed-in identity and the validated optional workspace UUID. Absence selects the existing library. Malformed input fails closed. Keep ownership predicates in every SQL path, including update, deletion, references, history and saved-query resolution. A workspace ID never grants access. Check authorization separately from owner lookup. Preserve the 404 and 403 distinction, optimistic base versions, conflict responses, transaction rollback and existing run audit fields.

Remove the pool dependency cycle by injecting a pool factory into both the configured target provider and the personal registry. Pass the same scoped repository to catalog expansion and run resolution. Keep direct SQL limited to the existing application-store adapter and approved database access boundaries. The [production plan](production-implementation-plan.md) still governs principal migration, target revocation, operational limits, retention and recovery.

### Compatibility decisions for the library and connection changes

* M15 retains the current owner policy. An owner can list, export historical versions and delete their own stored queries after losing access to the target. Opening the live query, expanding sources, restoring, writing and running still require current permissions. Workspace headers select only a partition of the authenticated owner's data. Revocation of history access requires a separate P2 decision.
* Clients can send a UUID in `X-Query-Studio-Write` with a create or update. A retry of the same write returns the original ID and version. A different payload under that ID conflicts. `GET /api/queries/writes/{id}` looks up the outcome within the same scope. `GET /api/queries/revision` returns a revision for comparing the library before and after an export. Existing clients can omit the write ID.
* M16 keeps the existing registration endpoints for compatibility. A client preparing one or more targets sends a fresh UUID in `X-Query-Studio-Attempt` on registration and candidate reads. The server binds that attempt to the authenticated owner. For example a SQLite chunk still returns 202 until complete. The last chunk returns the candidate's display metadata. Other requests continue to see the previous pool.
* Use `POST /api/personal/attempts/{id}/commit`, `DELETE /api/personal/attempts/{id}` and `GET /api/personal/attempts/{id}` for commit, cancellation and outcome lookup. A successful commit returns `{"status":"committed"}`. A cancelled attempt returns `{"status":"cancelled"}`. Repeating either terminal operation must report the winning outcome. No URL, password or file contents appear in the outcome.

## Enforcement and acceptance

1. Check resolved static and dynamic imports, re-exports and cycles in the build. Allow only known entry edges. Prohibit hidden access through ambient globals and injected catch-all service objects. Check server packages for reverse dependencies on REST, Vert.x and JDBC implementation types.
2. Run editor, format, projection and workflow tests with no DOM. Use deterministic clocks and deferred operations. Mount components with frozen input and an intent recorder. Assert no network, storage or document mutation during render or interaction.
3. Run the actual pages against Quarkus, SQLite and PostgreSQL. Verify downloads, reopening, SQL results, cancellation, conflicts, account isolation, layout and keyboard interaction. Keep coverage discovery recursive and require every expected module. Use the existing accessibility, security, demo and latency checks.
4. Retire compatibility code only when the old importing paths are empty, each command has one owner, both themes pass and the [completion criteria](modularisation-tasks.md#completion-criteria) are met.
