# Automated demo coverage

Each active [behaviour checklist](ui-concept-specification.md#behaviour-checklist) item has one primary assignment below. A scenario demonstrates the named interaction. Its browser tests also exercise variants and failure paths. Entries marked `browser` rely on the named Chromium suites. This keeps the tour from writing to the clipboard, downloading files, changing personal preferences or deliberately disrupting a connection.

Both pages run every scenario against SQLite and PostgreSQL. The two-sample tests switch from SQLite to PostgreSQL and back while leaving an unrelated third connection alone. The single-sample path closes and reopens Northstar. SQL import uses a bundled example through the normal file reader and parser.

| Scenario ID | Checklist IDs | Walkthrough or test responsibility |
| --- | --- | --- |
| `tables` | V1, V3, L6 | Tables, automatic joins and Relationships |
| `fields` | G1, S1, L5 | Fields and generated SQL |
| `databases` | C5, C11, C12, C14, C16, C17, C24, L10 | File › Open, the Open database dialog for samples, SQLite and PostgreSQL, focus, the title shortcut, Cancel, Save & continue, cleared search and reopening the saved edit after switching back |
| `criteria` | G6, R1, L4 | Filter and preview |
| `top` | G11 | Sorting and row limits |
| `totals` | G4 | Grouped aggregates |
| `crosstab` | G35 | Pivot by status |
| `headings` | D10 | Automatic, filled and custom crosstab headings |
| `parameters` | R3 | Prompt for a threshold |
| `calculated` | G9 | Calculated column |
| `sql` | S2 | SQL to design |
| `saving` | Q1, M6 | Create, rename and delete |
| `table` | L14 | Read-only table tab |
| `draft` | C13, S6, S8, Q3 | An invalid SQL draft, disabled Save, Cancel, correction, live design and Discard |
| `import` | S7, S10, G10, R7, M4 | A supplied .sql file, wildcard fields, column sizing, Hide and Unhide |
| `expression` | R10 | One result from an expression without a table |
| `joins` | V6, V16 | Remove, recreate and change a relationship to a left join |
| `grid` | G8, G16, G18, G22 | A marked error corrected with Zoom, AND, OR and a hidden filter |
| `properties` | G13, G30, G34 | Unique Records, Unique Values and a percentage limit |
| `builder` | G27, G31, L12 | Expression Builder, Lookup and General, a caption and decimal formatting |
| `typed` | G12, G37, R13 | Two declared types, sequential prompts and range checks |
| `union` | S3 | A SQL-only UNION and the combined results |
| `history` | Q2, Q6, Q7 | A description, reopening from File, History and restoring version one as version three |
| `sources` | V10, V11, V28 | A saved design in Add Tables and a query that reads from it |
| `keyboard` | G3, K1, K5, M1, M5 | F2, arrows, F6, moving a column and the Sort By submenu |
| `workspace` | V18, V21, G26, L7, L8, L9, L11 | Help, Options, pane controls, Arrange, Table Names and the split View menu |
| `browser` | C1, C2, C3, C4, C7, C8, C9, C10, C15, C18, C19 | ConnectingTest and ChoosingADatabaseTest cover startup, permissions, schemas, retries, narrow screens and late responses |
| `browser` | C20, C21, C22, C23, C25, C26 | NewConnectionTest opens SQLite files and PostgreSQL, checks failed setup, unsaved work, Forget, small screens and Recent files |
| `browser` | V2, V4, V5, V7, V8, V9, V13, V14, V15, V17, V19, V20, V22, V23, V24, V25, V26, V27, V29 | CanvasTest covers additional gestures, aliases, view labels, errors and compound joins |
| `browser` | G2, G5, G7, G14, G17, G19, G20, G21, G23, G24, G25, G28, G29, G32, G33, G36 | GridTest covers editing variants, resizing, ordering, keyboard input and persisted options |
| `browser` | S4, S5, S9 | OutputTest covers clipboard, downloads and naming |
| `browser` | R2, R4, R5, R6, R8, R9, R12, R14 | OutputTest covers limits, invalid, empty and null results, cancellation, reruns and typed output |
| `browser` | Q4, Q5, Q8, Q9, Q10, Q11, Q12, Q13, Q14, Q15 | SavingTest covers conflicts, schema drift, rejected saves, slow and unavailable versions, unloading and SQL view persistence |
| `browser` | F1, F2, F3, F4, F5, F6, F7, F8 | ProjectTest covers File commands, independent downloads and versions, reconnecting, recovery, recent projects and close |
| `browser` | K2, K3, K4, K6, K7, K8, K9, K10, K11, K12, K13 | KeyboardTest covers contrast, focus, reflow, shortcuts and overtype |
| `browser` | L1, L2, L3, L13 | LayoutTest covers panel resizing, positioning and extra grid rows |
| `browser` | U10, U11 | UnifyStyleTest checks the two layouts, branding and icons |
| `browser` | M2, M3 | MenuTest covers the other context menus, disabled commands and shortcut keys |
| `browser` | D1, D2, D3, D4, D5, D6, D7, D8, D9, D11, D12, D13, D14, D15, D16, D17, D18, D19, D20, D21, D22 | DemoTest and DemoSafetyTest cover controls, timing, interruption, ownership, errors and restoration |

## Maintaining coverage

Run `npm test` in `qs-ui` after editing the checklist. The tests load the [shared scenario registry](../../../qs-ui/src/main/resources/META-INF/resources/js/tour/scenarios.js) without mounting the panel, reject missing or duplicate assignments and check the [browser assignments](../../../qs-api/src/test/resources/browser-baseline.tsv). A row marked `both` applies to both routes. A dash records an additional regression without a checklist ID. UnifyStyleTest covers U10 and U11 together. D1 exercises the D10 headings walkthrough.

When adding a browser behaviour, record its checklist ID, route, profile and concrete suite, including subclasses that inherit the method. Run `mvn test "-Dtest=BrowserMatrixTest"` in `qs-api` to check the assignments against JUnit discovery. Preserve existing coverage when moving a test. The [full browser check](../../../README.md#building-and-testing) compares the resulting matrix with actual per-test Chromium captures.

Add a scenario to the shared registry, the [control driver](../../../qs-ui/src/main/resources/META-INF/resources/js/tour/driver.js), the [DemoCases title list](../../../qs-api/src/test/java/com/unify/querystudio/server/browser/DemoCases.java) and the table above. Add any scenario that presses Run to the SQL-before-Run test. Keep exact expected results in the walkthrough and verify the complete tour on both pages against both databases. Test user data, timing and failure paths with disposable fixtures in the browser suites.
