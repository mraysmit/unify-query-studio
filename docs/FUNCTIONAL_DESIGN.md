# Query Studio functional design

**Version 1.0 · Behavior specification · Updated 23 December 2026**

The [behavior checklist](#behaviour-checklist) governs both designer pages. The [technical design](TECHNICAL_DESIGN.md) describes how queries are compiled. See the [demo assignments](IMPLEMENTATION_PLAN.md#automated-demo-coverage) for test coverage and the [Access reference](archive/2026-12-21/access-reference.md) for the source comparison.

**Contents**

- [Product requirements](#product-requirements) · [Purpose and principles](#purpose-and-principles) · [Screen layout](#screen-layout) · [Connecting and the table list](#connecting-and-the-table-list)
- [Relationships canvas](#relationships-canvas) · [Query design grid](#query-design-grid) · [Query properties and parameters](#query-properties-and-parameters) · [Crosstab queries](#crosstab-queries)
- [Views](#views) · [Saving and opening queries](#saving-and-opening-queries) · [Open queries in tabs](#open-queries-in-tabs) · [Shortcut menus](#shortcut-menus) · [Keyboard and accessibility](#keyboard-and-accessibility)
- [Automated demo](#automated-demo) · [Where the prototype and Access differ](#where-the-prototype-and-access-differ) · [Behaviour checklist](#behaviour-checklist)

## Product requirements


The functional scope follows the prototype's UI concept; the non-functional requirements are what make it fit for enterprise use.

| ID | Requirement | Notes |
| --- | --- | --- |
| F1 | Open a database at startup or through *File › Open* or the title bar | Choose an authorised connection or add a private SQLite snapshot or approved PostgreSQL database |
| F2 | Load the catalog: schemas, tables, views, columns with full types, primary keys, foreign keys | Large schemas load lazily and are searchable: the table list reads names only, and a table's details are read when a query or the canvas uses it; *Find a table* filters the list |
| F3 | Add tables and saved queries to a canvas; foreign keys and Access's AutoJoin rule draw join lines automatically; rename a source through its Alias property | A second copy of a table is named Table\_1, as in Access. Renaming, resizable cards and Ctrl-click field selection are planned (2026-12-12) |
| F4 | Create, edit and remove join lines; choose one of Access's three Join Properties options, from a double-click or the line's shortcut menu | Join meaning must not depend on canvas position. The shortcut menu (*Join Properties…*, *Delete*) is planned (2026-12-12) |
| F5 | Design grid as in Access: Field, Table, Total, Sort, Show, Criteria and any number of or rows; Unique Values, Unique Records and Top Values; parameter prompts; Access's grid controls: Field and Table drop-downs, Insert Columns, Table Names, the Expression Builder, shortcut menus and keys | Cells hold standard SQL, parsed by Calcite; a criteria cell may leave out its column. The grid controls were added 2026-12-12 and are built: UI concept specification, checklist items V22–V29, G22–G37, K5, R13 and R14. Top Values as a percentage, Unique Records, column properties, designer options, one-at-a-time parameter prompts and crosstab queries are built as well (2026-12-12), as Access has them, with their SQL decided in *Decisions needed and risks*; Shift-click selects a range of fields, as in Access, and no longer joins |
| F6 | SQL view that updates as the design changes, and a design view rebuilt from edited SQL where representable | Unrepresentable SQL stays in SQL view only |
| F7 | Run a query and see a typed result preview, to check the design | Preview only; result exports are dropped (2026-11-28): other systems run the SQL |
| F8 | Save, open, rename and share queries | Stored on the server, not in the browser |
| N1 | Security: authenticated users, per-connection permissions, read-only access, no client text executed verbatim | See the security model |
| N2 | Multiple databases from one canonical query, added without changing the core | Calcite `SqlDialect` per target |
| N3 | Bounded cost: statement timeouts, row limits, cancellation, request size limits | Defaults set by an administrator |
| N4 | Auditability: who ran what SQL against which connection, when, how many rows | Structured log, retained per policy |
| N5 | Responsiveness: design-to-SQL feedback under 200 ms for typical queries | Each table is read only when a query uses it; checked by `ResponsivenessTest` on a 1,000-table catalog, and by `EditSpeedTest` from leaving a cell to the new SQL |
| N6 | Suite consistency: look, feel and usability identical to Unify, which every product follows | One theme and the same controls, states, keyboard behaviour and wording across the suite. Required before release |

## Purpose and principles

This specification defines what users see and do in Query Studio. The screen layout and the behaviour both come from the Microsoft Access query designer; the prototype, `query-studio.html`, supplied the first layout, replaced by Access's on 2026-12-13.

- **One suite.** Query Studio, Unify and annper are one suite, so their look, feel and usability must be identical, and all follow Unify (decided by the user, 2026-12-23). Access decides how query design works. Unify decides how it looks and how shared controls behave. `/unify.html` is the page for users.
- **Layout from Access** (decided 2026-12-13, when the user pointed out the major differences). The screen is laid out as Access's: a ribbon, the Navigation Pane, one query window with the field lists above the grid, views that replace one another, docked panes on the right and a status bar. The prototype's look (colours, type) stays where Access's layout does not depend on it; Microsoft's own artwork, logos and theme colours are not copied.
- **The core requirement is to copy the Microsoft Access query designer** (restated by the user, 2026-12-12). Where the prototype and Access differ, Access wins, even when that removes something the prototype added; a feature of the Access query designer is in scope unless it depends on Access SQL. Features outside the designer (the datasheet, the wizards, the Relationships window) are not.
- **Behaviour from Access.** Wherever the Access query designer defines how something works (join options, the Total row, naming, messages), Query Studio does the same. **SQL is standard SQL**: cells do not use Microsoft Access SQL syntax, and results are what the target database returns (decided 2026-11-28). The [Access reference](archive/2026-12-21/access-reference.md) records that behaviour with sources.
- **Conflicts are resolved explicitly.** Where the prototype and Access differ, the last section lists each difference and its resolution.
- **Not an implementation.** Nothing here prescribes a data structure. The suite's [shared baseline](IMPLEMENTATION_PLAN.md#shared-production-baseline--1) sets the framework and component library.

The prototype's own code, data model and criteria parser are not part of this specification.

## Screen layout

The screen is Access's workspace, as the [Access reference](archive/2026-12-21/access-reference.md#the-screen-and-the-query-window) records it from the books' screenshots (decided 2026-12-13; it replaces the prototype's stacked page).

![Design view in Query Studio, laid out as Access's](images/ui-screen-layout.png)

- **Title bar.** A Quick Access Toolbar with *Save* at the left, then *Query Studio* and the connection's name, as Access shows the database's name.
- **Ribbon.** Access's tabs (L9): *File*, which opens Backstage view (L10) with Query info, Open, New query, Save query, Close database and Options, *Home*, *Create*, *External Data*, *Database Tools*, and *Query Design*, which is chosen while a query is open. The quick guide is the title bar's *?*. *Query Design* has Access's groups, in Access's order: **Results** (*View*, whose arrow lists Design View, SQL View and Datasheet View; *Run*); **Query Type** (*Select* and *Crosstab*, the one in use pressed); **Query Setup** (*Add Tables*, *Insert Rows*, *Delete Rows*, *Builder*, *Insert Columns*, *Delete Columns*, *Return*); **Show/Hide** (*Totals*, *Parameters*, *Property Sheet*, *Table Names*). Make Table, Append, Update, Delete, Union, Pass-Through and Data Definition are left out: they change data or are SQL-only, and Query Studio reads. Three commands Access lacks stay in Query Setup: *Join*, so a join can be made without dragging (WCAG 2.1.1), *Arrange*, and *Import SQL*, which opens a `.sql` file as a new query (S10). *Unique Values* leaves the ribbon: as in Access, it is a property.
- **Navigation Pane** down the left: a search box, then the groups *Tables* and *Queries*, each folding up at its header, with plain rows of icon and name; « shuts the pane to a narrow bar and opens it again.
- **Query window** in the rest of the space, under a document tab with the query's name (*Query1* style naming is not copied: a new query is *Untitled query*). Several queries can be open at once in the [planned tabs](#open-queries-in-tabs). Nothing scrolls the page; the panes scroll inside the window.
- **Views.** *Design view* shows the upper pane (field lists and join lines) and the lower pane (the grid), with one split bar between them and no headings or captions. *SQL view* and *Datasheet view* replace the design in the same window, as in Access. The View button, the status bar's view buttons and the upper pane's shortcut menu switch between them; Run shows Datasheet view.
- **Panes on the right.** *Add Tables* and the *Property Sheet* dock at the right of the query window, which narrows to make room, as Access for Microsoft 365's task panes do.
- **Status bar.** The query's state at the left (*Ready to run*, *Running…*, *N rows · N ms*); at the right the connection's database type, *Overtype* while it is on, and the view buttons Datasheet, SQL and Design.

**Features added 2026-12-12.** Features dated 2026-12-12 below come from comparing this specification with the Access query designer on that day. All are built (phase 6 of the technical design's delivery plan), each test-first with a browser test in the behaviour checklist.

**An alternative page in Unify's styling** (asked for 2026-12-13). `/unify.html` is Query Studio as it was before it took Access's layout (commit `2f631a2`: the sidebar, top bar, toolbar, canvas, grid and the output panel's SQL and Results tabs, with that day's behaviour), in the Unify project's styling, from its `ui-mockup`: the navy rail (`#11223b`), the blue accent (`#2c60ce`) with its teal and amber, the soft page (`#f4f7fb`), Inter and Cascadia Code, the 3 px focus ring and the Unify brand. The prototype's violet is turned to Unify's blue at the same lightness, so the page keeps the contrast its tests ask for; where a Unify colour is paler than they allow (its card borders), the darker shade of the same hue is used. It is signed into as the main page is, shares the server, and has its own copy of that day's script and browser tests (`unifyui`, on SQLite, with that day's connecting tests on PostgreSQL as well; checklist U1). Changes to the Access page do not reach it unless asked for.

**Functions brought over from the Access page** (asked for 2026-12-13), each in the Unify page's own styles, its look unchanged: Access's shortcut menus, item for item, as the *Shortcut menus* section has them, less the document tabs this layout has no place for, with *SQL View* and *Datasheet View* choosing the output panel's tabs; renaming and deleting saved queries; the results' Copy, Field Width, Hide and Unhide Fields; *1* and *∞* on join lines a foreign key backs, and *Relationships…*; the grid's `Name: expression` in the Field cell in place of the Alias row, Move Column Left and Right on a cell's menu, and nine criteria rows, only the first two labelled; opening a table read-only, in the Results tab, labelled as the table's; and the property sheet showing what is selected and only its properties. Opening a table takes a double-click, so a click on a table in the sidebar selects it, as in Access, and its ✓ or + adds it.

**The Access layout, in Unify's styling** (asked for 2026-12-13, after the functions above). The Unify page then took every layout point of the Access page, so the two pages now differ in their styling alone: the title bar, the ribbon and its File tab's Backstage view; the Navigation Pane, with *All Objects*, its « shutter and its groups; the query window, whose Design, SQL and Datasheet views replace one another, chosen from the View button, the status bar's view buttons or the document tab's menu; tables opened in their own document tabs; Add Tables and the Property Sheet docked at the right, with their tabs; and Access's field lists, join lines and grid. It is the Access page's markup and script, copied, with the Access page's checklist run against it (`unifyui`, on SQLite and PostgreSQL), in Unify's styling: its rail (`#11223b`) for the title bar and the Navigation Pane, the soft page, the blue accent for Run, the chosen ribbon tab underlined in blue, Inter and Cascadia Code, the Unify brand in the title bar, and the Unify mockup's chevron on the Navigation Pane's groups. The Access page's violets are turned to Unify's blues at the same lightness, as for U1. U1–U9 described the page before this; their behaviour is now the Access page's checklist's.


## Connecting and the table list

The user picks a database first; its tables, views and saved queries then fill the sidebar, and a new query opens with the Add Tables pane showing, as Access does.

**Choosing a connection**

- On the start card or in *File › Open*, **Open database** offers authorised Northstar samples under **Demo databases**. Users with personal connection access can also choose a SQLite file or enter PostgreSQL connection details. The server validates the database before switching. Passwords are cleared after submission.
- SQLite opens a read-only snapshot. PostgreSQL uses a live connection. Personal entries are available to the signed-in account until the server restarts or the user chooses *Forget* on an inactive connection. Reconnecting the same target makes its saved queries available again.
- The last database opened successfully opens automatically on the next visit. If that fails, the start card offers the available databases again.
- **Recent files** shows up to ten successfully opened databases on the start card and in *File › Open*. The most recent appears first. Other available databases appear below the list. Reopening an entry uses the same unsaved-changes prompt as any switch. **Clear list** leaves the connections available.
- *Close database* in Backstage view returns to the list. Unsaved changes trigger the unsaved-changes prompt first. *New query* keeps the same database open.
- *Open* in Backstage view lists personal and non-demo configured databases above saved queries. The current entry is marked *open now* when listed. Samples are available only through **Open database**. The database's name in the title bar opens the same list.
- While the database opens, a dialog names it. *Cancel* or Esc keeps the current workspace. A failed switch explains the problem and keeps the current query, even if the user had chosen to discard edits. A successful switch clears the previous table search and opens Add Tables.
- The title bar shows the database name with a drop-down arrow. The status bar shows the database type. The refresh button in the Navigation Pane reads the catalog again.

**Navigation Pane**

- Down the left, as Access's: headed *All Objects*, a search box that filters the tables as the user types, then the groups *Tables* and *Queries*, each folding up at its header. « shuts the pane to a narrow bar labelled *Navigation Pane*, and » opens it again; whether it is shut is kept in the browser.
- One row per table or view: its icon and name, a *view* tag for views; nothing says whether it is in the query, as in Access (the prototype's ✓ and + went on 2026-12-13).
- As in Access, a click selects a table, and a double-click or Enter opens it: its first 100 rows, read-only, under its own document tab beside the query's, which its × closes (L14). Dragging a row onto the upper pane adds it to the query where it is dropped; Add Tables adds it too.
- *Queries* lists the user's saved queries; clicking one opens it. As in Access, a saved query is dragged into the upper pane, or added from Add Tables' *Queries* tab, to be a source (the prototype's + button went on 2026-12-13).

**Add Tables pane**

- A pane docked at the right of the query window, as Access for Microsoft 365's Add Tables task pane is (2026-12-13; it was a dialog). It is opened from the ribbon's *Add Tables* and automatically for a new query, and stays open while the design is worked on; Esc in it, or its ×, closes it.
- Tabs as in Access: *Tables*, *Links*, *Queries*, *All*, with a search box. *Links* says the connection has no linked tables, as Query Studio reads one database (L12).
- Several sources can be chosen at once; *Add Selected Tables* adds each to the canvas, and foreign keys draw their join lines automatically. A source can also be dragged from the pane into the upper pane, as in Access.
- Double-clicking a source in the pane adds it at once, as in Access's Show Table dialog, and the pane stays open for more.
- Adding a source that is already on the canvas adds a second copy named `Customers_1`, as in Access.

## Relationships canvas

The canvas is the upper pane of the Access designer: a plain grey area, scrolling both ways, with each source as a field list (here called a card) and each join as a line between two fields, drawn as Access draws them (2026-12-13).

**Table cards**

- A card has a title bar with the source's name (or its alias, such as `Customers_1`), centred, as Access's field list has; there is no close button. Delete on the selected card, or *Remove table* on its shortcut menu, removes the source along with its grid columns and joins. Hovering over the title says whether it is a table, a view or a saved query.
- The field list starts with `*` (all fields), then one row per field: a key icon on primary-key fields and the name, as in Access. Hovering shows the database's declared type and whether the field is required.
- Cards are moved by dragging the header, or with the arrow keys when the header has focus (10 px a step). The pointer is a grab hand over the header and the normal arrow over the fields. *Arrange* lays cards out in rows of three.
- The canvas scrolls when cards extend beyond it. Card positions are saved with the query but never change its meaning.
- A card is resized by dragging its right edge, bottom edge or lower-right corner, as Access's field lists are, or with Shift and the arrow keys on its focused header (10 px a step). A long field list then shows more fields; one too short for its fields scrolls, and join lines follow it. Sizes are saved with the layout.
- Clicking a card's header selects the card; Delete then removes the source, as the × does and as Delete does in Access. Selecting a join line or a grid column lets go of it.
- **Renaming a source.** A source's *Alias* property renames it in the query, as Access's field list property sheet does: `Customers_1` can become `Buyers`. The SQL says `Customers AS Buyers`, and the card (in its place), its joins, the grid's Table row and every criteria cell and expression that names it follow; the server rewrites a cell where its parse names the source, and leaves the rest as typed. An alias already used by another source, or not a name (empty, with a dot or a double quote, or spaces at either end), is refused with the reason, and the alias stays.

**Adding fields to the grid**

- Double-click a field, press Enter on a focused field, or drag it onto the grid. Dragging `*` adds `Table.*`.
- Double-clicking a card's header selects all its fields; dragging that selection adds them all, as in Access. Clicking a field selects it alone. From the keyboard, Enter on the header selects all the fields and Enter on a selected field adds them all.
- As in Access's field lists, Ctrl-click adds a field to the selection or takes it out, and Shift-click selects the range from the last field clicked; dragging the selection adds all its fields, in the card's order.
- A field (or a selection of fields) dropped on a grid column is inserted before that column, as in Access; dropped on the empty column, it goes to the end.

**Creating joins**

- Drag a field onto a field of another source. Access's rule applies: the source dragged from becomes the left side.
- An alternative kept from the prototype: *Join* in the toolbar picks both fields in a dialog. The prototype's Shift-click join was removed (2026-12-12), because Shift-click selects a range of fields in Access. Dragging a selection of several fields onto another source's field joins only the field dragged.
- Foreign keys create joins automatically when a source is added, as do fields that share a name and type where one side is a primary key (Access's AutoJoin rule). Automatic joins can be deleted.
- Sources with no line between them are cross-joined, without a warning, as in Access.

**Join lines**

- A line connects the two fields, leaving each with a short level stub, as in Access. For an outer join it carries an arrow pointing to the side that shows only matching rows. A join that a foreign key backs, however it was made, shows *1* at the key's end and *∞* at the foreign key's, as Access does where a relationship enforces referential integrity. The prototype's label (`INNER`, `LEFT`, `RIGHT`) is gone (2026-12-13); the line's name says the join type to a screen reader.
- Several lines between the same two sources form one compound join.
- Clicking a line selects it; Delete removes it. Double-clicking opens Join Properties.
- Right-clicking a line opens its shortcut menu, as in Access: *Join Properties…*, where the join type is chosen, and *Delete*; see *Shortcut menus*.

**Join Properties dialog**

The dialog names the left and right source and field, and offers Access's three options, word for word:

1. Only include rows where the joined fields from both tables are equal.
2. Include ALL records from '*left source*' and only those records from '*right source*' where the joined fields are equal.
3. Include ALL records from '*right source*' and only those records from '*left source*' where the joined fields are equal.

The dialog also has a *Remove join* button, kept from the prototype. Joining fields of different types is refused with an explanation.

A *New…* button, as Access's Join Properties has, picks two sources and fields for another join, starting from the join's own two sources; another pair of fields between them makes a compound join. Dragging also joins one field pair at a time, even when several fields are selected.

**Ambiguous outer joins.** When an outer join points toward an inner join, or two outer joins point toward each other, the lines involved are highlighted and Access's message is shown: "The SQL statement could not be executed because it contains ambiguous outer joins. To force one of the joins to be performed first, create a separate query that performs the first join and then include that query in your SQL statement."

## Query design grid

The grid is the lower pane, with one column per query field and one row per property, laid out as Access's (2026-12-13): row labels ending in a colon down its left, a thin blank selector bar over each column, cells left blank until filled (no hints), drop-down arrows only in the cell being edited, the Show box centred, and empty columns on to the pane's right edge. Its rows, options and criteria behave as the Access design grid does.

**Rows, top to bottom**

| Row | Shown | Content |
| --- | --- | --- |
| Field | Always | Field name, `Table.*`, or an expression; an output name goes before it, as Access's `Name: expression`, and stays in the cell; taking it out of the cell takes the name away. Also a drop-down, as in Access (its ▾ or Alt+Down), listing `Table.*` and the fields of the column's source, or every source's fields named with it in the empty column; it opens on the cell's own field, the arrow keys move, Enter or a click chooses, and Esc or a click elsewhere closes it |
| Table | Unless *Table Names* is off | A drop-down of the sources, as in Access, which limits the Field drop-down; a source without the column's field leaves the column waiting for one of its fields. Blank and fixed for an expression |
| Total | When *Totals* is on | Group By, Sum, Avg, Min, Max, Count, StDev, Var, Expression, Where |
| Sort | Always | Blank (not sorted), Ascending, Descending. Sorts take priority from left to right across the grid, as in Access, so moving a column changes the order |
| Show | Always | Checkbox; Spacebar toggles it |
| Criteria | Always | Standard SQL condition; the column may be left out |
| or | Always, then unlabelled rows to nine in all, and any number more | Further alternative criteria rows |

**Columns**

- Clicking a column's selector bar selects it, as in Access; Delete then removes it. Columns are dragged by the selector bar: a column dropped on another takes its place, and one dropped on the empty column goes to the end. From the keyboard, a cell's shortcut menu has *Move column left* and *Move column right*, which Access lacks (WCAG 2.1.1).
- Typing a name or expression into the empty column's Field cell adds a field, as in Access; so does its drop-down. The prototype's *+ Add field* button and dialog are gone (2026-12-13).
- Removing a source from the canvas removes its columns.
- *Insert column* (beside *Insert row*, or the cell's shortcut menu) adds an empty column before the selected one, or at the end when none is selected, as Access's Insert Columns does. An empty column is left out of the SQL until a field is typed into it. *Delete column* removes the selected column, as Access's Delete Columns does; it is disabled while no column is selected.
- Ctrl+Space selects the column of the focused cell, as in Access; Delete then removes it.
- A column is made wider or narrower at its selector bar's right edge, by dragging or with the arrow keys on the edge (10 px a step), as results columns are; double-clicking the edge fits the column to its contents, as in Access. Widths are saved with the layout.
- *Table Names* in the toolbar hides or shows the Table row, as Access's Table Names button does. Whether a new query shows it is a designer option.

**Designer options.** An *Options* dialog, opened from Backstage view, holds three settings that apply to new queries, as Access's Tables/Queries options do (*Enable AutoJoin* to every source added). Each user's choices are kept in the browser; Cancel changes nothing:

- *Show Table Names*: on by default.
- *Enable AutoJoin*: on by default. When it is off, only foreign keys draw join lines when a source is added.
- *Output All Fields*: off by default. When it is on, new queries start with Output All Fields set.

**Total row**

- Turning *Totals* on adds the row and sets every column to Group By, as in Access.
- Sum, Avg, StDev and Var are offered only for number fields. First and Last are not offered: Access returns an arbitrary row of the group for them, and its sort does not control which. Min and Max cover the reliable uses.
- Expression is for a field expression that already contains aggregates.
- Choosing Where clears Show and keeps it cleared. Ticking Show on a Where column is refused with Access's wording: "Query Studio can't display the field for which you entered Where in the Total row." To show the field, the user adds it a second time.
- Output names follow Access: `SumOfTotal`, `CountOfOrderID`; an unnamed expression is `Expr1`, `Expr2`.

**Criteria rows**

- Conditions in one row must all hold (AND); rows are alternatives (OR), as in Access. The prototype's hint saying so went with the grid's header (2026-12-13); the quick guide says it.
- *Insert Rows* adds a criteria row above the selected one; *Delete Rows* removes it. There is no fixed limit on rows. As in Access, the grid shows nine criteria rows, or the query's if it has more: only the first two are labelled (*Criteria:*, *or:*), and criteria typed into an empty row below the query's rows are another alternative, the rows between staying empty (L13).
- Under a Group By or aggregate column, criteria filter the grouped results; under a Where column they filter rows before grouping. The user sees this from the column's Total setting, as in Access.
- Criteria are standard SQL, for example `>= 100`, `'Completed'`, `LIKE 'S%'`, `IS NULL`. A cell may leave out its column (`>= 100` means "this column >= 100"; a bare value means equality), or be a complete condition. The prototype's footnote of examples went with the panel's captions (2026-12-13); the quick guide has them.

**Editing a cell**

- Shift+F2 opens a Zoom box for long expressions, as in Access: the cell's text in a large box. OK (or Enter) puts it back into the cell, which updates the design as typing would; Cancel (or Esc) leaves the cell. Either way the cell has focus again. A *Font* button changes the Zoom box's font and size, as Access's does; the choice is kept in the browser for the next Zoom.
- *Builder* (toolbar, Ctrl+F2, or the cell's shortcut menu) opens Expression Builder on the cell's text, laid out as Access's: the expression in a large box at the top, a row of operator buttons, and three lists below that work together. *Expression Elements* lists the query's sources (saved queries used as sources among them), then Functions, Constants and Operators. *Expression Categories* lists what the chosen element holds: a source's fields, the groups of standard SQL functions the connected database runs (Text, Numbers, Dates and times, Conversion and conditions, Aggregates), the constants, or the operator groups Arithmetic, Comparison, Logical and String. *Expression Values* lists the items in the chosen category. Double-clicking a field, function, constant or operator inserts it at the cursor, and the box can be typed in. A function is inserted with its arguments as placeholders (`«text»`); the first is selected, and clicking one selects it, to be typed over or deleted. Fields are inserted qualified by their source (`"Orders"."Total"`). OK puts the expression into the cell, as Zoom's OK does; the toolbar's Builder works on the grid cell last used, or the empty column. Access's forms, reports and Common Expressions are left out: Query Studio has no forms or reports.
- F2 switches a cell between editing its text and moving between cells, as in Access: while moving, the arrow keys go to the neighbouring cell, skipping rows with nothing to edit, and typing replaces the cell's text. Tab moves along the row and on to the next row, Shift+Tab back; from the last cell, Tab goes to the empty column's Field cell.
- Cell text is kept as typed. SQL edited in SQL view comes back into the grid in Calcite's standard SQL form, for example `IN ('A', 'B')` and `DATE '2026-11-01'`.
- An invalid cell gets a red outline and the message on hover, with the characters at fault underlined. Other cells stay editable.

**The `Table.*` column** has no Sort, Total or Criteria; those cells are disabled, with Access's guidance: add the field separately with Show cleared.

## Query properties and parameters

Query-wide settings live on the ribbon for the common ones and on the Property Sheet (F4) for all of them, as in Access. The Property Sheet is a pane docked at the right of the query window, as Access's is (2026-12-13): headed *Property Sheet*, then *Selection type:* *Query Properties*, *Field Properties* (a grid column selected) or *Field List Properties* (a card selected), and the properties of that selection only, each name on the left of its value. What a property does is said in the status bar while it has the focus, as Access does. Clicking the upper pane outside the cards selects the query again.

| Setting | Where | Behaviour, as in Access |
| --- | --- | --- |
| Totals | Toolbar toggle (Σ) | Shows the Total row |
| Unique Values | Toolbar toggle (the prototype's *Distinct*) and property sheet | Removes duplicate rows over the shown fields |
| Unique Records | Property sheet | As in Access, it returns each record of the source the shown fields come from once, the other sources only filtering; setting it clears Unique Values, and setting Unique Values clears it. With one source it changes nothing, as in Access. The SQL is standard, not Access's `DISTINCTROW`: the shown source is alone in FROM and the other sources move into a correlated `EXISTS`. It can't be written for a totals query, with Output All Fields, with shown or sorted fields from several sources, with a shown expression, or with an outer join to the shown source; the SQL tab then says why, as for any design error |
| Column Headings | Property sheet, crosstab queries only | Fixes which column headings a crosstab shows and in what order: values such as `'Shipped'` or `3`, separated by commas, as Access's property lists them. Empty, the crosstab's columns are read from the data each time it is compiled, and show greyed; *Fill from data* puts them in the property to be edited |
| Top Values | Toolbar box (*Return*: 5, 25, 100, 5%, 25%, All, or typed on the property sheet) and property sheet | Returns the first *n* rows in sort order (`FETCH NEXT n ROWS ONLY`), or, as Access's Return box does, the first *n*% of them: a percentage such as `12%`, or a decimal between 0 and 1 (`0.2` is 20%). The share is rounded up, as Microsoft's SQL Server does, because Access documents no rule: 12% of 20 rows is 3 rows. Anything else is refused with the reason. The SQL is decided in the technical design |
| Output All Fields | Property sheet | Outputs every field of every source, so the grid needs only sort and criteria columns |
| Description | Property sheet | Free text shown with the saved query |
| Alias of a source | Property sheet, while a card is selected | Renames the source in the query, as a field list's Alias property does in Access; see *Renaming a source* |
| A column's properties | Property sheet, while a grid column is selected | As Access's field properties in a query: Caption (the results column's heading; the field's name and the SQL do not change), Description (shown when pointing at the heading, where Access uses the status bar), Format (Access's named formats for the column's kind: number, date and time, or Yes/No; all of them for an expression; none for text) and Decimal Places (for the number formats with places). The results preview applies them at once. They are saved with the query and do not change its SQL. Access's Input Mask, Smart Tags and Lookup properties are left out: they act on editing, and the preview is read-only |

**Parameters**

- A named parameter is written `:name` in a criteria cell or expression, for example `>= :MinTotal` (decided 2026-11-28), and is prompted for at Run. The same parameter used twice asks once. The SQL Query Studio hands on keeps `:MinTotal`. A saved query used as a source brings its parameters with it: Run asks for them after the query's own, and a name used in both asks once.
- *Parameters* in the toolbar opens a dialog listing each prompt with its data type, as Access's Query Parameters dialog does. As in Access, a type can be declared there for each parameter (or left *As used*, the type the criteria give it), and Run then refuses a value that is not of that type. Declared types are saved with the query, and the SQL Query Studio hands on shows each as a `CAST`.
- On Run, a dialog asks for each parameter in turn, one at a time, as Access's Enter Parameter Value does. The values are remembered for the session and offered again next time. As in Access:
  - A value of the wrong type is reported and asked for again, and the query runs again.
  - Cancel stops the run.
  - OK with nothing typed gives NULL.
  - A parameter alone in a Field cell outputs the value entered.
- An undeclared parameter takes the type its use gives it, as standard SQL does; Access treats every undeclared parameter as text. A parameter whose use gives no type, such as one alone in a Field cell, is text, as in Access.
- On the property sheet, Output All Fields, Unique Values and Unique Records are Yes/No drop-downs, as in Access, and double-clicking one moves it to its next value.

## Crosstab queries

*Built 2026-12-12.* As in Access, *Crosstab* on the toolbar turns the query into a totals query and adds a Crosstab row to the grid, below Total; the Show row goes, since the Crosstab row says what is output. The row offers *Row Heading*, *Column Heading*, *Value* and *(not shown)*. A column that is *(not shown)* still groups and filters.

- A crosstab needs at least one row heading, exactly one column heading and exactly one value, which is an aggregate. Each heading is grouped or aggregated. A Where column is not shown.
- The results have the row headings down the left, a column for each value of the column heading in sorted order, and the value where they meet.
- The *Column Headings* property fixes which headings appear and in what order, as in Access, where a heading left out or misspelt is silently not shown.
- Standard SQL has no crosstab, so the technical design settles the SQL. With Column Headings set, the crosstab is one aggregate per heading (`SUM(CASE WHEN … THEN … END)`).
- In Access, a crosstab without Column Headings gets its columns from the data each time it runs. Query Studio's output is one SQL statement that other systems run, so its columns are fixed when the SQL is written (decided 2026-12-12). When a crosstab is complete and Column Headings is empty, the designer reads the heading's values in the data, sorted, each time it compiles the query, as Access reads them each time it runs, and writes the SQL with them. The property stays empty, as in Access, and shows them greyed, so the user sees the columns the SQL has; *Fill from data* puts them in the property to be edited. Saved, the SQL names the values there were then, and the query reopens reading them again. (Changed 2026-12-17: the designer used to fill the property itself.)
- A Count cell with no rows shows 0, where Access leaves it blank; a Sum, Avg, Min or Max cell is empty, as in Access.
- *Crosstab* again turns it back into a totals query, and turning Totals off ends the crosstab. Setting a column's Total to Where takes it out of the crosstab, as it clears Show.
- A crosstab that lacks a part, or has one wrong, says so in the SQL tab: a Value that is not a total such as Sum or Count, a Column Heading that is not Group By, criteria on the Value, or a sort on the Column Heading or Value (Column Headings sets the order of the columns; the row headings sort the rows). Criteria on the Column Heading choose the rows the crosstab counts.
- The headings are read without values for parameters, so a crosstab whose criteria have parameters says its headings can't be read; they are typed in Column Headings instead.

## Views

As in Access, the query window shows one view at a time: Design view (the field lists above the grid), SQL view or Datasheet view (decided 2026-12-13; until then a panel under the grid held the prototype's *SQL* and *Results* tabs). The View button's list, the status bar's view buttons and the upper pane's shortcut menu switch between them, and Run shows Datasheet view. A new or opened query starts in Design view, or in SQL view if it was saved there.

A problem with the query that belongs to no single cell (an incomplete crosstab, ambiguous outer joins, a join between fields of different types) shows in a notice above the panes in Design view, and above the SQL in SQL view. Access says the same in a message when the query is run; Query Studio says it as the design changes.

**SQL view**

- Shows the complete SQL for the connected database, the SQL Query Studio hands on, with line numbers and syntax colouring, updated as the design changes. It is written from Calcite's plan, so it may differ in form from the design while meaning the same (for example Unique Values written as `GROUP BY`, or a saved query used as a source written out in full).
- The user can edit it. Clicking the SQL opens the editor on the standard SQL the design is saved as (decided 2026-11-29). Leaving the editor or pressing Ctrl+Enter applies the edit: the canvas and grid are rebuilt from the SQL.
- Typing fills the design as well. After a short pause, SQL the designer can show rebuilds the canvas and grid while the editor keeps the focus; SQL it cannot read yet is reported above the editor and the design is left as it was. SQL it cannot show becomes SQL only when applied, never while typing. An empty query's SQL view says that SQL can be typed there.
- A bare `*` in the SQL comes into the grid as a `Table.*` column for each source, in the order the sources are named, where the `*` stands (decided 2026-12-07). Output All Fields is written the same way, so a saved query with it set reopens with those columns in the grid; the query is the same.
- SQL the designer cannot show (a UNION, a non-equality join, a subquery in FROM it cannot place) switches the query to SQL-only. The canvas and grid are replaced by a notice in Access's words, for example "Query Studio can't represent the join expression … in Design view". The query still runs and saves.
- Actions above the SQL, which Access lacks: *Copy SQL* and *Export* (downloads a `.sql` file).
- *Import SQL*, in the Query Design tab's Query Setup group, is the way back from *Export* (asked for 2026-12-17). It opens a `.sql` file as a new query named after the file, once unsaved changes are dealt with. The file's SQL fills the canvas and grid as edited SQL does, or the query becomes SQL only; the semicolon ending the file's statement is dropped. A file with no SQL, or SQL that cannot be read, says why, and the open query stays. The imported query is not saved until Save.

**Datasheet view**

- *Run* (or Ctrl+Enter outside the SQL editor, or Datasheet View) runs the query on the database and shows Datasheet view, as Access does.
- A results table shows a row number column, the output columns with their names, numbers right-aligned, and `NULL` in grey italics for missing values. Results are read-only.
- Each column is resized at its header's right edge, by dragging or with the arrow keys on the edge (10 px a step); text too long for the column ends in an ellipsis. Widths are kept by column name until the page is reloaded, so running again keeps them.
- The preview holds the first 100 rows; when there are more, the footer's record count reads `100+` and says so.
- While a query runs, *Run* becomes *Cancel*.
- An error replaces the table with the database's or Query Studio's message, and the grid cells at fault are marked.

**Status bar**, at its left: *Ready to run*, *Query changed · run to refresh*, *Running…*, or *N rows · N ms*. Any change to the design clears the previous results so stale rows are never shown.

## Saving and opening queries

Queries are saved on the server with every version kept, and reopen in the view they were saved in, as Access queries do.

- **Name.** The query name in the top bar is edited in place, as in the prototype; Enter confirms it. A new query is called *Untitled query*.
- **Save.** *Save* or Ctrl+S saves a new version. The first save of an untitled query asks for a name.
- **New query.** *New query* starts an empty design and opens the Add Tables pane.
- **Opening.** Clicking a saved query in the sidebar opens it with its layout restored. The open query is highlighted in the list.
- **Unsaved changes.** Opening another query, starting a new one or changing connection with unsaved changes offers *Cancel*, *Discard & continue* and *Save & continue*. An unfinished SQL edit disables *Save & continue* and explains how to return to the draft. Leaving the page with unsaved changes invokes the browser's own prompt. The [planned tabs](#open-queries-in-tabs) remove the question when opening or starting a query. Unsaved work is not kept to come back to later (decided 23 December 2026).
- **Someone else saved first.** If another user saved a newer version since this one was opened, Save offers to open the newer version or save this one as a copy. Nothing is overwritten silently.
- **Schema changes.** If a table or field the query uses no longer exists or has changed type, the query opens with the affected cards, lines and cells marked and the reason shown. Nothing is dropped silently.
- **Versions.** A query's history lists its versions with author and time; any version can be opened or restored.
- **Sharing.** The owner can share a query with named users or groups, as viewers or editors. Deferred until there are other users: not built, and not in the checklist.

## Open queries in tabs

**Decided 22 December 2026. Not built yet.** A user can keep as many queries open as they wish, each under its own document tab. There is no limit on the number of tabs. Today the page holds one query and asks about unsaved changes before it opens another.

- **Opening.** *New query*, opening a saved query and *Import SQL* each open a new tab. The other tabs are left as they are, so none of these asks about unsaved changes. Opening a query that is already open selects its tab.
- **One database at a time.** All tabs use the database named in the title bar. Switching or closing the database closes every tab.
- **Each tab is separate.** It keeps its own design, view, unfinished SQL, selection, scroll position, results and status. The Navigation Pane, designer options and remembered parameter values are shared.
- **Saving.** *Save* and Ctrl+S save the query in the selected tab only. A tab with unsaved changes is marked. A new query is *Untitled query*, then *Untitled query 2* and so on, until it is saved under a name.
- **Closing.** Closing a tab with unsaved changes offers *Save*, *Discard* and *Cancel*. *Close All*, closing the database and switching database ask about each unsaved query in turn, showing its tab. No tab closes until every question is answered and, for a switch, the new database is ready. *Cancel* leaves every tab open. A query already saved along the way stays saved.
- **Running.** A query keeps running when the user selects another tab, and its rows appear in its own tab. Closing the tab stops it. A user can run four queries at once, unless the server is set up otherwise. One more is refused with a message, and nothing already running stops. Open tabs are not limited.
- **Reloading.** A reload brings back every query tab with its unsaved changes and selects the same one. Results are not kept. Read-only table tabs close, as they do now.
- **Older and newer versions.** A version chosen in *History*, or the newer version offered after a save conflict, opens in that query's own tab after the usual question about unsaved changes.

**Planned checklist items.** Move each item to the [behaviour checklist](#behaviour-checklist) with its first failing browser test, and assign it in the [coverage map](IMPLEMENTATION_PLAN.md#automated-demo-coverage).

| Item | Behaviour |
| --- | --- |
| T1 | *New query*, a saved query and *Import SQL* open in a new tab without a question. The other tabs keep their unsaved changes. |
| T2 | Opening a query that is already open selects its tab and adds none. |
| T3 | Going to another tab and back keeps the design, view, unfinished SQL, selection, scroll position and results. |
| T4 | A run started in one tab finishes there while another tab is selected. A run over the user's limit says so and can be tried again. |
| T5 | *Save* saves only the selected tab. Unsaved tabs are marked on screen and in their accessible names. |
| T6 | A tab closes from its × or its menu, asking only if it has unsaved changes. The tab to its right is selected next, or the one to its left if it was last. |
| T7 | *Close All*, *Close database* and a database switch ask about each unsaved query. *Cancel* at any question, or a failed switch, leaves every tab open. |
| T8 | A reload restores every query tab in order, with unsaved designs and unfinished SQL, and selects the same tab. |
| T9 | Renaming an open query renames its tab, and its next save reports no conflict. An open query can't be deleted, whichever tab is selected. |
| T10 | Another version opens in the query's own tab. |
| T11 | After the last tab closes, the query window is empty and offers *New query* and *Open*. Commands that need a query are disabled. |
| T12 | With more tabs than fit, the strip scrolls, the selected tab stays in view and a list names every open query. The page does not scroll sideways at 320 px. |
| T13 | Left, Right, Home and End move along the tab strip, and focus stays visible. |
| T14 | A saved query used as a source is read as last saved. Saving it in one tab updates the tabs that use it. |

**Checklist items that change when this is built:** Q3, L10 and S10 (no question before a new, opened or imported query); C11, C13, C19 and C21 (switching covers every open query); Q13 (leaving the page with unsaved changes in any tab); M2 and M3 (*Close* and *Close All*); D1, D12 and D22 (the demo leaves every tab as it was).

**Check in Access before building:** how it asks about several unsaved objects on *Close All*, which tab it selects after closing one, and its keys for moving between open objects. The [Access reference](archive/2026-12-21/access-reference.md#shortcut-menus-read-from-access) records only the tab menu. Browsers keep Ctrl+Tab and Ctrl+W for themselves. The unsaved mark and the list of open queries are Query Studio's additions.

## Shortcut menus

Right-clicking opens a shortcut menu of the commands for the thing clicked, as in Access (built 2026-12-12; made Access's item for item on 2026-12-13). Shift+F10 or the Menu key opens the same menu for the focused element. The arrow keys move through the menu (round from the last item to the first, past greyed items), Enter chooses, Right opens a submenu and Left or Esc closes it, Esc closes the menu and gives the focus back, and a click elsewhere closes it. The menu stays inside the window.

**The rule** (decided 2026-12-13): each menu has Access's items, in Access's order and words, with its separators and the shortcut keys it shows, as the [Access reference](archive/2026-12-21/access-reference.md#shortcut-menus-read-from-access) records them from Access itself. An item Query Studio cannot carry out, because the database is read-only or Query Studio has no such thing, is shown greyed, as Access greys a command that does not apply. Items Access hides (Reconvert, Hangul Hanja Conversion, source control) are left out, and so are the datasheet's filters by a cell's value, which Access builds from the value. Query Studio's own additions come last, after a separator.

| Right-click on | Items (greyed in *italics*) |
| --- | --- |
| The empty upper pane | SQL View, Datasheet View \| Show Table…, Parameters… \| Query Type ▸ (Select Query, Crosstab Query, *Make Table Query…*, *Update Query*, *Append Query…*, *Delete Query*), SQL Specific ▸ (Union, which opens SQL view; *Pass-Through*, *Data Definition*) \| Relationships… \| Properties… \| Close (closes the query, after the unsaved-changes prompt; a new query takes its place) |
| A join line | Join Properties, Delete [Del] |
| A card's title bar or one of its fields | Open (a table or view: its rows in its own tab; a saved query: opened and run), Design View (a saved query: opened in Design view; *a table or view*), Size to Fit, Remove Table \| Properties… |
| A grid cell | Totals, Table Names (each marked when it is on, as Access marks them) \| Cut, Copy, Paste \| Build…, Zoom… \| Properties… \| Move Column Left, Move Column Right (Query Studio's, so a column moves from the keyboard; not on the empty column). On a list or check box, *Cut*, *Copy*, *Paste*, *Build…* and *Zoom…* |
| A property on the Property Sheet | *Build…*, Zoom… \| Cut, Copy, Paste; on a list, all greyed |
| SQL view's text | Cut, Copy, Paste (the SQL shown opens in the editor first) |
| The query's document tab | Save, Close \| Close All \| Design View, SQL View, Datasheet View (read from Access) |
| A table's document tab | *Save*, Close \| Close All \| *Design View*, Datasheet View |
| The datasheet's empty part | Query Design, SQL View \| *Cut*, *Copy*, *Paste* \| *Font…*, *Datasheet…*, Unhide Fields \| Close |
| A datasheet cell | *Cut*, Copy, *Paste* \| *Sort Ascending*, *Sort Descending* |
| A datasheet column heading | *Sort Ascending*, *Sort Descending* \| Copy (the column's values), *Paste* \| Field Width, Hide Fields, Unhide Fields, *Freeze Fields*, *Unfreeze All Fields* |
| A datasheet row's number | *New Record* [Ctrl++], *Delete Record* \| *Cut*, Copy (the row), *Paste* \| *Row Height…* |
| A table in the Navigation Pane | Open, *Design View* \| *Export* \| *Rename*, *Hide in this Group*, *Delete* \| *Cut*, *Copy*, *Paste* [Ctrl+V] \| Object Properties |
| A saved query in the Navigation Pane | Open, Design View, SQL View \| *Export* \| Rename, *Hide in this Group*, Delete \| *Cut*, *Copy*, *Paste* [Ctrl+V] \| Object Properties |
| A group's header in the Navigation Pane | Sort By ▸ (Sort Ascending, Sort Descending), *View By*, *Show all groups* \| *Rename*, *Delete* \| Expand Group, Collapse Group, Expand All, Collapse All \| *Show Only This Group*, *Hide*, *Unhide* \| *Paste* [Ctrl+V] |
| The Navigation Pane's empty part | *Category*, Sort By ▸ (Sort Ascending, Sort Descending), *View By*, *Show all groups* \| *Paste* [Ctrl+V] \| Search Bar (shows or hides the search box) |

Rename edits a saved query's name where it is, as Access's does: Enter or leaving it keeps the name, as a new version, and Esc leaves it as it was; an empty name, or one another query has, is refused with the reason. Delete asks first, in Access's words, and removes the query with every version; an open query is not deleted, as Access refuses to delete an open object. Field Width asks for the column's width in pixels, with Access's *Best Fit*; Hide Fields hides the column from the preview and Unhide Fields lists the columns with a box each, as Access's Unhide Columns does. Object Properties shows the object's name, kind and, for a table, its qualified name; for a saved query, its description and versions. Sorting, filtering and changing the datasheet stay with the query: the preview is read-only.

## Keyboard and accessibility

Everything the mouse can do has a keyboard route, using Access's keys where Access has them and the prototype's otherwise.

| Key | Action | From |
| --- | --- | --- |
| Ctrl+Enter | Run the query (in the SQL editor: apply the SQL) | Prototype |
| Ctrl+S | Save | Prototype |
| F4 | Open or close the property sheet | Access |
| Shift+F2 | Zoom box for the current cell | Access |
| F6 | In Design view, move between the upper pane and the grid (Shift+F6 too); each pane gets back the element that last had focus in it | Access |
| Spacebar | Toggle Show in the grid | Access |
| Enter on a field | Add it to the grid | Prototype |
| Arrow keys on a card header | Move the card 10 px | Prototype |
| Delete | Remove the selected join line or grid column | Access |
| Esc | Close a dialog or a shortcut menu | Prototype |
| Shift+F10, Menu key | Open the focused element's shortcut menu | Access |
| Ctrl+F2 | Builder for the current cell | Access, *unverified*: recorded on 2026-11-28 from Microsoft's keyboard page, which no longer lists it on 2026-12-12; no other source read confirms it |
| F2 | Switch a grid cell between editing and moving between cells | Access |
| Arrow keys, while moving in the grid | Go to the neighbouring cell | Access |
| Tab, Shift+Tab in the grid | Go along the row, on to the next or previous row | Access |
| Ctrl+Space | Select the focused cell's grid column | Access |
| Ctrl+Up, Ctrl+Down in the grid | Go to the column's first or last row | Access |
| Insert in a text box | Switch between inserting and overtyping, where a typed character replaces the one after the cursor; the status bar says *Overtype* while it is on | Access |
| A letter in a grid list | Choose the next item that starts with it, such as *a* for Ascending and *d* for Descending in Sort | Access |
| Delete on a selected card | Remove the source | Access |
| Shift+arrow keys on a card header | Resize the card 10 px | Query Studio |
| Ctrl-click on a field | Add the field to the selection or take it out | Access |
| Shift-click on a field | Select the fields from the last one clicked | Access |

**Accessibility.** The target is WCAG 2.1 AA:

- Every control has a visible focus state and an accessible name.
- Joins can be created without dragging, through the Join dialog.
- Errors are announced to screen readers as well as outlined.
- Text meets AA contrast. Several of the prototype's light-grey labels do not, so they change colour.
- The borders of the upper pane and the grid have at least 4.5:1 contrast against the page and against the panel, above the 3:1 AA asks of the edges of interface components; the prototype's were 1.2:1 and hard to see, and 3:1 still read as pale.
- The grid's lines, between rows and between columns, have at least 4:1 contrast against the cells; the prototype's were 1.1:1.
- Table cards stand out on the canvas: the card border has the panels' 4.5:1, the lines under the header and each field the grid's 4:1, and the header is a shade darker than the field list (at least 1.3:1) while its title keeps 4.5:1.

**Pane sizes.** The split bar between the upper pane and the grid moves space between them, as Access's does: drag it, or focus it and use the arrow keys (10 px a step). The size is kept in the browser for the next visit; they are a preference, not part of a query.

**Desktop only.** Query Studio is a desktop application for desktop browsers; there is no phone or tablet layout. A narrow window still works, because a desktop window zoomed to 400% is only 320 px wide: below 700 px the sidebar, top bar and toolbar wrap above the panels (K9, WCAG 1.4.10).

## Automated demo

After opening a database, choose **Run demo** in the designer’s title bar beside *?* to open a panel at the bottom left. Tick scenarios, choose a speed (Slow, Normal, Fast, or Instant for a test run) and press **Run**.

- A pointer moves to each control and clicks, double-clicks, right-clicks, types or chooses, as a user would, through the designer's own controls; its bubble names each action, for example "Double-click: Customers", and the panel's caption narrates the scenario.
- Every query a scenario builds is shown in SQL view before it runs, once the SQL has caught up with the design's last change, and checked against what the design asks for (the criteria's WHERE, the sort and row limit, GROUP BY and SUM, a crosstab's CASE WHEN columns, a parameter, a calculated field). Run is pressed from SQL view.
- After each result (query results, the SQL, Relationships, an opened table) the demo holds for about four seconds at Normal speed, its caption saying what is shown, so it can be read before the next step.
- Each scenario's checks appear with ✓ or ✗ as they run, against answers known from the Northstar sample's data; when the run ends, the panel says how many passed.
- Pause and Stop work at any time, and time spent paused does not count towards a step's time limit. The panel can be minimised, or closed when no demo is running.
- While it runs, a transparent layer takes the clicks, and keys outside the panel do nothing. The pointer and the panel stay above the designer's dialogs.

| Scenario | Shows |
| --- | --- |
| Add tables and see their relationships | Add Tables, the join line AutoJoin draws from the foreign key, and Database Tools' Relationships |
| Choose fields and read the SQL | Double-clicking fields into the grid, and the SQL view |
| Switch databases and keep your edits | File › Open, Open database for samples, SQLite and PostgreSQL, the title shortcut, Cancel, Save & continue, a fresh design and reopening the saved edit after switching back |
| Filter with criteria and run | A criterion, Run, and the rows in Datasheet view |
| Sort, and keep the top values | A descending sort and Top Values 5 |
| Group and total | Totals, Group By and Sum |
| Turn it into a crosstab | A crosstab's Row Heading, Column Heading and Value |
| Choose a crosstab's columns | Column Headings empty, with the headings read from the data greyed; *Fill from data*; and typed headings fixing the columns and their order |
| Ask for a value when it runs | A parameter in the criteria, and Enter Parameter Value |
| Write a calculated field | `Name: expression` typed into the grid's empty column |
| Edit the SQL, and the design follows | Editing the SQL, and the grid rebuilt from it |
| Save, rename and delete a query | Save As, then Rename and Delete from the Navigation Pane's menu |
| Open a table read-only | A table opened from the Navigation Pane under its own tab |
| Protect an unfinished SQL draft | An invalid SQL draft, disabled Save, Cancel, correction, live design and Discard |
| Import a SQL file and explore results | A supplied .sql file, wildcard fields, column sizing, Hide and Unhide |
| Calculate without a table | One result from an expression without a table |
| Build a manual outer join | Remove, recreate and change a relationship to a left join |
| Fix criteria and combine filters | A marked error corrected with Zoom, AND, OR and a hidden filter |
| Choose distinct values and a percentage | Unique Records, Unique Values and a percentage limit |
| Build and format an expression | Expression Builder, Lookup and General, a caption and decimal formatting |
| Declare and supply parameters | Two declared types, sequential prompts and range checks |
| Run a SQL-only query | A SQL-only UNION and the combined results |
| Reopen and restore a saved version | A description, reopening from File, History and restoring version one as version three |
| Use a saved query as a source | A saved design in Add Tables and a query that reads from it |
| Navigate the grid and shortcut menus | F2, arrows, F6, moving a column and the Sort By submenu |
| Explore the workspace and options | Help, Options, pane controls, Arrange, Table Names and the split View menu |

Each scenario starts on `northstar` with a new design and default options. The panel waits for any active user run or save. To show an actual switch, configure a second disposable sample as `northstar-secondary` and grant the viewer access. With one sample the demo closes and reopens Northstar after saving the edit. Other connections are excluded from the tour. If setup fails the tour stops and the panel offers a retry.

- The designer keeps the original connection, query, SQL editor, search, table tabs, result preview, options, pane state and parameters locally. Restoration also works when the original server is unavailable.
- The demo uses only the IDs returned by its own saves. Cleanup waits for pending saves and names any ID the server refuses to delete. The audit log retains the actions. Import uses a bundled example without opening a file picker.
- The panel publishes JSON in `data-results`. See the [coverage map](IMPLEMENTATION_PLAN.md#automated-demo-coverage) for walkthroughs and browser tests, including timing, accessibility and failure paths.
## Where the prototype and Access differ

Where the two differ, Access's behaviour wins, unless the prototype adds something Access lacks without contradicting it; then both are kept.

| Topic | Prototype | Access | Resolution |
| --- | --- | --- | --- |
| Output name | Separate Alias row | `Alias: expression` in the Field row | Access (2026-12-13): the Alias row is gone; `Name: expression` in the Field cell names the column |
| Adding a source already on the canvas | Refused with a message | Adds a second copy, `Customers_1` | Access |
| Join line | Text label (`INNER`, `LEFT`) | Arrow toward the matching-only side; *1* and *∞* where a foreign key enforces the relationship | Access (2026-12-13) |
| Creating joins | Drag, Shift-click, Join dialog | Drag | Drag and the Join dialog; Shift-click is Access's range selection (decided 2026-12-12) |
| Join option wording | "Matching records only", "All records from the left table" | "Only include rows where the joined fields from both tables are equal", "Include ALL records from '…'" | Access |
| Removing duplicates | *Distinct* toggle | Unique Values property | Access (2026-12-13): the property only |
| Criteria rows | Criteria plus one *or* row | Any number of rows, Insert Rows and Delete Rows | Access |
| Total options | Group By, Count, Sum, Avg, Min, Max | Adds StDev, Var, Expression, Where | Access, without First and Last (arbitrary results) |
| Criteria on a Group By column | Applied in WHERE | Applied in HAVING | Access |
| Default output names | `sum_total`, duplicates get `_2` | `SumOfTotal`, `Expr1` | Access |
| Criteria syntax | SQL-like: `'Completed'`, `IS NULL` | Access: `"Completed"`, `#dates#`, `Is Null`, rewritten on leaving the cell | Standard SQL, as the prototype (decided 2026-11-28) |
| Wildcards | `*` and `?` translated to `%` and `_` | `* ? #` by default, `% _` in ANSI-92 mode | `%` and `_`, standard SQL |
| Text comparisons | Case-sensitive | Case-insensitive | As the target database defines them (decided 2026-11-28) |
| SQL view | Read-only preview | Editable; the grid is rebuilt from it | Access |
| SQL dialect | Dropdown in the toolbar | Not applicable | Removed; the connection sets it |
| Hidden columns on reopening | Stay where they were | Reported to move to the right (Access 2003 help; unverified now) | Prototype |
| Field type badges | Shown on each field | Not shown | Access (2026-12-13): the type shows on hover |
| Top Values, Parameters, property sheet | Absent | Present | Access |
| Shift-click on a field | Starts a join | Selects a range of fields | Access (decided and built 2026-12-12). The Shift-click join (V12) was removed; joins are made by dragging and through the Join dialog |
| Shortcut menus | Absent | On join lines, field lists, the upper pane and the grid | Access (built 2026-12-12) |
| Top Values as a percentage | Absent | The Return box offers percentages | Access (built 2026-12-12; dropped on 2026-11-29 because Calcite does not write `FETCH … PERCENT`, then solved with `QUALIFY`) |
| A column's properties | Absent | Description, Format, Caption and other field properties on the property sheet | Access (built 2026-12-12) |
| Crosstab queries | Absent | A query type with a Crosstab row | Access (built 2026-12-12; out of scope until then) |
| Parameter prompts | Not applicable | One prompt at a time | Access (built 2026-12-12) |
| Unique Records | Absent | Unique Records property (`DISTINCTROW`) | Access (built 2026-12-12), in standard SQL |
| Screen layout | A page: sidebar, top bar, toolbar, then canvas, grid and output panel stacked and scrolling | Ribbon, Navigation Pane, one query window, status bar | Access (2026-12-13) |
| SQL and results | A panel under the grid with *SQL* and *Results* tabs, always showing | Design, SQL and Datasheet views replace one another in the query window | Access (2026-12-13) |
| Grid | A header row with the field's name, ‹ › and ×; hints in empty cells; *+ Add field* | Labels ending in a colon; a blank selector bar over each column; blank cells; empty columns to the edge | Access (2026-12-13). Moving and removing a column from the keyboard stays, on the column's shortcut menu |
| Field lists | Coloured header with ×, type badges, a dot on fields in the grid | Title bar with the name, field names only | Access (2026-12-13) |
| Add Tables, property sheet | A dialog over the page; a sheet over the page | Panes docked at the right; the property sheet a two-column list | Access (2026-12-13) |

**Deliberate departures from Access**, all recorded as decisions in the technical design:

- Layout (2026-12-13): the ribbon's tabs hold only the Access commands Query Studio carries out (Home has no Sort & Filter, Find, Window or Text Formatting; Create has only Query Design; External Data only an SQL file; Database Tools only Relationships, read-only); Backstage view has no Save As, Print, Account or Feedback; the Query Type group has only Select and Crosstab. Three commands Access lacks stay on the ribbon, *Join* (a join without dragging, WCAG 2.1.1), *Arrange* and *Import SQL*; SQL view adds *Copy SQL* and *Export*; a grid cell's menu adds *Move column left* and *Move column right*. A table opened from the Navigation Pane is read-only and shows its first 100 rows. Microsoft's colours, icons and logos are not used.

- Results are a read-only preview of the first 100 rows, there to check the design; there is no result export, because Query Studio's output is the SQL and other systems run it. Access datasheets can be editable and unbounded.
- Undeclared parameters take the type their use gives them, where Access makes them text (standard SQL).
- First and Last are left out of the Total row, because Access documents their result as arbitrary and no target database reproduces its row order.
- Only queries that read are in scope: select and crosstab (moved into scope and built 2026-12-12). Make Table, Append, Update and Delete change data, and Query Studio connects read-only.
- Access returns a totals query's groups sorted by its Group By columns even without a sort, because its engine sorts to group. Query Studio adds no sort the design does not ask for, so results come in the order the database returns them (standard SQL, decided 2026-11-28).
- Access's results datasheet can sort, filter and show a Total row of its own. The preview cannot: those belong in the query.
- Database Tools' *Relationships* lists the foreign keys between the query's tables, read-only: there is no Relationships window to edit them. Joins are drawn automatically from the database's own foreign keys, which Query Studio reads and does not change.
- The query wizards (Simple Query, Find Duplicates, Find Unmatched) are not planned. Each builds a design the canvas and grid can already build by hand. Find Unmatched, for example, is a left outer join with `IS NULL` criteria.

## Behaviour checklist

Each behaviour below has an end-to-end test that drives the page in a real browser (Chromium, through Playwright), signed in as a user would. The checklist is phase 4's gate; with PostgreSQL added, it is part of the definition of done. Test names start with the item's code, in the classes named in each heading (`qs-api/src/test/java/dev/mars/querystudio/api/ui/`). Every item runs twice: on SQLite, and on PostgreSQL in the class of the same name ending `OnPostgresqlTest` (the `OnPostgresql` test profile points the same connection at PostgreSQL). Where the two databases write different SQL or report different types, the test states what each writes; the exact SQL is the shared suite's golden files' concern.

**Connecting and the table list** (`ConnectingTest` and, for C11–C19, `ChoosingADatabaseTest` with SQLite and PostgreSQL available together, plus `NewConnectionTest` for C20–C26)

- C1. The start card lists authorised non-demo connections. Northstar samples appear in the Open database dialog, including for users without personal connection privileges.
- C2. Picking a connection fills the sidebar and opens a new query with the Add Tables pane.
- C3. The last connection used opens automatically on the next visit.
- C4. *Close database* returns to the start card and focuses Open database or the first available connection.
- C5. *Find a table* filters the table list as the user types.
- C6. Retired with the ✓ and + markers (2026-12-13): as in Access, the Navigation Pane does not say whether a table is in the query.
- C7. On a database with schemas, the table list shows each table's schema before its name, *Find a table* matches schema and name, and a table is added by schema and name, so its SQL names both (`ConnectingOnPostgresqlTest` only).
- C8. A database schema named `queries` is left out of the table list, and the sidebar says why: in SQL that name means the user's saved queries (`ConnectingOnPostgresqlTest` only).
- C9. A user who may use no connection is told to ask an administrator for access.
- C10. A table list that cannot be read again is reported (a server out of reach, or the server's message), and the list is kept; a message stays until the next key or click (K11).
- C11. *File › Open* lists authorised non-demo databases above saved queries. The active shortcut is marked when present. Choosing the current database changes nothing. Choosing another asks first over unsaved changes (Cancel keeps the query), then opens it as the start card does, and it is the one opened on the next visit.
- C12. The database's name in the title bar opens *File › Open*, focused on *Open*.
- C13. An incomplete SQL draft prompts before switching, even during parsing. Cancel preserves the text. Save cannot substitute the previous design.
- C14. The opening dialog names the database. Esc or Cancel returns immediately to the workspace or start card. A cancelled request cannot complete a later attempt.
- C15. A failed catalog or saved query read reports the error and preserves the previous database and edits. A failed automatic reopen returns to the chooser and clears the failed preference.
- C16. Switching clears the table search. A late refresh from the previous database cannot replace the new table list.
- C17. The start card and File keep focus out of the designer. Tab and Shift+Tab cycle within File. Esc returns focus to the control that opened it.
- C18. Saved queries meet text contrast requirements on the Open page. At 320 px the database list and all three unsaved-changes actions fit without horizontal scrolling.
- C19. Results, table previews, source additions and saved queries requested before a switch cannot replace the new database's work.
- C20. Open database opens a user-selected SQLite file from the start card. A preview, saved query and reload use the new database. During the final registration commit the Cancel button is disabled and Escape leaves progress visible.
- C21. File › Open › Open database opens a PostgreSQL database after successful validation. Resolve unsaved changes before sending credentials or uploading bytes. Cancel preserves the original design, clears the password and creates no connection.
- C22. Invalid files and rejected servers show an error in the form, clear the password and leave the current workspace intact.
- C23. An authorised user without configured databases can add one. Forget removes a personal connection after confirmation and leaves the original file and saved queries intact.
- C24. The demo shows both personal database types and uses the dialog to open only authorised samples. It never submits personal connection details.
- C25. Connect and Cancel remain visible when the PostgreSQL fields need scrolling.
- C26. Recent files survives Close and reload for the same account in this browser. A successful manual open moves the entry to the top without duplication. Failed or cancelled opens, automatic reopens and demo activity leave the order unchanged. Samples and unavailable connections are excluded. Forget removes the entry and Clear list clears only history on the start screen and in File. Someone else who signs in to the same browser gets their own last database, designer options, pane sizes and Navigation Pane, and never those of the first account.

**Relationships canvas** (`CanvasTest`)

- V1. A card shows `*` and each field, with a key on primary-key fields, and the declared type on hover.
- V2. Adding a table already on the canvas adds a second copy named `Customers_1`.
- V3. Foreign keys draw inner join lines when a source is added.
- V4. × removes a source with its grid columns and joins, and lets go of its selected fields.
- V5. Dragging a field onto another source's field joins them; the source dragged from is the left side. A field dragged onto a field of its own source is not joined, and the user is told to add a second copy.
- V6. Join Properties offers Access's three options word for word; an outer join shows an arrow and its label. *Remove join* deletes the line, and so does Delete on a selected line. Enter or Space on a focused line opens Join Properties.
- V7. A join between fields of different types is marked, with "Type mismatch in expression."
- V8. Ambiguous outer joins are reported in Access's words on the source where they meet.
- V9. Each arrow key on a focused card header moves the card 10 px that way.
- V10. The Add Tables pane has Tables, Queries and All tabs, and adds several sources at once. Queries lists the saved queries, All lists both, and the search filters the list or says there is nothing to add.
- V11. A saved query is added to the canvas as a source.
- V13. A saved query that asks for parameters is added as a source; Run asks for its parameters.
- V14. Double-clicking a card's header selects all its fields, and dragging the selection onto the grid adds them all; Enter on the header and Enter on a selected field do the same.
- V15. Pointing at a card shows the normal arrow over its fields and a grab hand over its header, which moves the card when dragged; the query then has unsaved changes, which a click alone does not make.
- V16. The toolbar's *Join* picks both tables and fields, and the join type, in a dialog; with fewer than two sources it says so, and two fields of one source are refused.
- V17. A table dragged from the table list onto the canvas is added where it is dropped.
- V18. *Arrange* puts the cards back in rows of three.
- V19. A database view is marked as a view in the table list, in the Add Tables pane and on its card.
- V20. A source the server cannot add is reported, and no card is drawn.
- V21. The title bar's *?* shows the quick guide to making a query.
- V22. Right-clicking a join line, or Shift+F10 or the Menu key on a focused line, opens Access's join menu, *Join Properties* and *Delete* [Del]; the arrow keys move round it, Enter chooses, and Esc closes it and gives the focus back.
- V23. A card's title bar and its fields, `*` included, have Access's field list menu: *Open*, *Design View*, *Size to Fit* (a resized card gets back the size that shows all its fields), *Remove Table* and *Properties…*; a click elsewhere closes it and chooses nothing.
- V24. A selected card's Alias property renames the source: the card, its joins, the Table row and the criteria that name it follow, and the name survives saving and opening; a name in use or not a name is refused, and the alias stays. Without a selected card, the sheet shows no alias.
- V25. A card is resized by its right edge, bottom edge and corner, or with Shift+arrow keys on its header, and keeps its size when the query is saved and opened again; a click or the right button on a handle changes nothing.
- V26. Clicking a card's header selects the card, and Delete removes the source with its columns and joins; selecting a column lets go of the card.
- V27. Ctrl-click adds a field to the selection or takes it out, Shift-click selects a range of fields and joins nothing, and dragging the selection adds all its fields in card order. Dragging it onto another source's field joins only the field dragged. (V12, the prototype's Shift-click join, was removed for it on 2026-12-12.)
- V28. Double-clicking a source in the Add Tables pane adds it, and the pane stays open.
- V29. Join Properties' *New…* starts from the join's two sources and adds a join; another pair of fields between the same sources makes a compound join.

**Query design grid and properties** (`GridTest`)

- G1. Double-clicking a field adds a grid column, marks the field on its card, and updates the SQL; so does dragging the field onto the grid.
- G2. Enter on a focused field adds it.
- G3. *Move column left* on a cell's shortcut menu moves its column, the first column staying first; the selector bar selects a column and Delete removes it.
- G4. *Totals* adds the Total row set to Group By; Sum, Avg, StDev and Var are offered only for number fields.
- G5. Choosing Where clears Show; ticking Show on a Where column is refused in Access's words.
- G6. Criteria on one row are ANDed; rows are ORed. Emptying a cell drops its condition.
- G7. *Insert row* adds a criteria row above the selected one; *Delete row* removes it, or empties it when only two rows are left.
- G8. An invalid cell is outlined, marked invalid for screen readers, and shows the message on hover. A problem stays marked while other cells are edited, and its mark and message go once it is fixed.
- G9. Typing `Name: expression` into the empty column adds a calculated field with that alias. A field, `Table.field` or `Table.*` typed there is added when the cell is left; blank text adds nothing. A name that two sources share is marked as ambiguous until `Table.field` chooses one, as Access refuses such a name when the query runs. With no tables on the canvas the query has no FROM: `mycol: test` gives `SELECT "test" AS "mycol"` (its column marked, as no table has a field `test`), and `mycol: 1 + 1` runs; such SQL typed in SQL view opens as a grid with no field lists. SQL view shows the SQL of a design with a marked column, its problems above it. (Asked for 2026-12-17.)
- G10. The `Table.*` column has no Sort, Total or Criteria.
- G11. Unique Values and Top Values change the SQL; Top Values back to All removes the limit.
- G12. *Parameters* lists each `:name` with the type the criteria give it, including one typed just before; with none, it says how to write one.
- G13. F4 opens and closes the property sheet, and so do *Properties* and the sheet's close button; Output All Fields changes the SQL; Top Values and Unique Values set on the sheet change the SQL and the toolbar.
- G14. Delete removes the selected grid column; clicking the row labels keeps the selection.
- G15. Retired with the *+ Add field* button (2026-12-13): the empty column's Field cell and its drop-down add fields, as in Access.
- G16. A criteria or Field cell that cannot be read, or that names something the database does not have, underlines the characters at fault, once however often the design compiles; correcting the cell clears it.
- G17. A column dragged by its header onto another column takes that column's place; dropped on the empty column it goes to the end, and dropped on itself nothing changes. The drop mark goes when the drag leaves the grid.
- G18. Shift+F2 in a cell opens the Zoom box with the cell's text; OK (or Enter) puts the edited text into the cell and updates the SQL, Cancel leaves the cell, and the cell has focus again. In the empty column, OK adds the column; OK without a change leaves the cell and the results as they were.
- G19. A column's Field cell takes a field of its own source (preferred when another source has the same name), `Table.field`, `Table.*` or `Name: expression`; emptying it changes nothing.
- G20. An output name typed before the field (`Customer: name`), Sort and Show change the SQL.
- G21. The grid takes only fields and columns dropped on it; text dragged out of a cell or a card header starts no move.
- G22. Right-clicking a grid cell, or Shift+F10 in it, opens Access's grid menu; Cut, Copy and Paste use the clipboard (and say so when the browser refuses it), Zoom opens on the cell, Totals and Table Names toggle, and Move Column Left and Right move the cell's column. On a list or check box Cut, Copy, Paste, Build… and Zoom… are greyed, and the empty column has no Move Column items; the menu stays inside the window.
- G23. The Field cell's drop-down (▾ or Alt+Down) lists `Table.*` and the fields of the column's source, opening on the cell's own field; the arrow keys, Enter, a click, Esc and a click elsewhere work it. The Table row is a drop-down of the sources that limits the Field list, and the empty column lists every source's fields named with it.
- G24. *Insert column* adds an empty column before the selected one, or at the end; the SQL leaves empty columns out until a field is typed into one, and a grid of empty columns has no SQL yet. *Delete column* removes the selected column, and is disabled while none is selected.
- G25. A field dropped on a grid column is inserted before it, and a selection before it in card order; dropped on the empty column, it goes to the end.
- G28. A grid column is resized at its header's edge, by dragging or with the arrow keys, and double-clicking the edge fits it to its contents; it keeps its width when the query is saved and opened again. Other keys, a drag with the right button and double-clicks elsewhere leave it.
- G29. Sorts take priority from left to right: moving a sorted column changes the ORDER BY.
- G30. Top Values takes a percentage (5% or 25% in the Return box; typed as `12%` or as a decimal between 0 and 1 on the property sheet) and returns that share of the rows in sort order, rounded up; anything else is refused; the percentage is saved with the query.
- G31. A selected column's Caption, Description, Format and Decimal Places are set on the property sheet and saved with the query; Format offers the formats of the column's kind (none for text, all for an expression). The results preview shows the caption as the heading, the description on pointing and the formatted values, also at once after a change; the SQL does not change.
- G26. *Table Names* hides and shows the Table row.
- G27. *Builder*, Ctrl+F2 and the grid menu open Expression Builder with its three lists. Choosing an element fills the categories, choosing a category fills the values, double-clicking a field, function, constant or operator inserts it at the cursor, and OK puts the expression into the cell and updates the SQL. The operator buttons insert their operator; a function comes with its argument placeholders, the first selected, and a click on one selects it; a field comes qualified by its source. Only the functions the database runs are offered (no OVERLAY on SQLite), and a list the server cannot give is empty.
- G32. The Zoom box's *Font* button changes its font and size, and the choice is kept for the next Zoom, also after a reload.
- G33. The *Options* dialog's *Show Table Names* and *Output All Fields* apply to new queries, and *Enable AutoJoin* to every source added (off: only foreign keys draw joins); the choices are kept for the user, and Cancel changes nothing.
- G37. The Parameters dialog declares a type for a parameter, or leaves it as used: the SQL shows a declared type as a `CAST`, Run refuses a value that is not of it, and the declaration is saved with the query.
- G34. Output All Fields, Unique Values and Unique Records are Yes/No drop-downs on the property sheet, and double-clicking one moves it to its next value.
- G35. *Crosstab* adds the Crosstab row and removes the Show row. A crosstab with one row heading, one column heading and one value shows a column per heading value; complete without Column Headings, it has them read from the data at each compile, shown greyed in the empty property and read again when the saved query is opened; the property fixes the columns and their order, and *Fill from data* puts the headings read in it. An answer that comes for a design since changed is not shown, so headings typed meanwhile stand. A crosstab without its parts says what is missing, one whose criteria have parameters says its headings can't be read, and *Crosstab* again turns it back into a totals query.
- G36. Unique Records, with the shown fields from one source and another source filtering, returns each record of that source once; setting it clears Unique Values, and setting Unique Values clears it; a design it can't be written for says why.

**Output panel** (`OutputTest`)

- S1. SQL view shows the complete SQL with line numbers, updated as the design changes.
- S2. Clicking the SQL, or Enter on it, opens it for editing. Edited SQL, applied with Ctrl+Enter or by leaving the editor, rebuilds the canvas and grid, and cards keep their places; Esc closes the editor without applying. Saved queries used as sources keep their fields; a source whose fields cannot be read shows only `*`.
- S3. SQL the designer cannot show switches the query to SQL only; it still runs, and the editor, *Copy SQL* and *Export* use its SQL.
- S4. *Copy SQL* puts the complete SQL on the clipboard; with no SQL yet, or no clipboard, it says so.
- S5. *Export* downloads the SQL as a `.sql` file named after the query (`query.sql` if the name has no letters or digits); with no SQL yet, it says so.
- S6. Typed SQL fills the canvas and grid without Ctrl+Enter, and the editor keeps the focus; unfinished SQL leaves the design and says what is wrong; SQL the designer cannot show becomes SQL only only when applied. A reply about SQL that has since changed is ignored, also when it comes while the fields of its sources are read, and a server error is shown.
- S7. `SELECT *` comes into the grid as the table's `Table.*` column.
- S8. Ctrl+Enter on SQL that cannot be read says why (or shows the server's error), and the editor stays open with the design as it was; SQL naming a field its table does not have still fills the design, with the field marked.
- S9. An emptied query name becomes "Untitled query"; Enter leaves the name.
- S10. *Import SQL* (Query Setup) opens a `.sql` file as a new, unsaved query named after the file, without `.sql`: its SQL fills the canvas and grid, a trailing semicolon dropped, or SQL the designer cannot show becomes SQL only. Over unsaved changes it asks first, and Cancel keeps the open query. A file with no SQL, or SQL that cannot be read, says why and leaves the open query as it was. (Asked for 2026-12-17.)
- R1. *Run query* shows a results table with a row-number column and numbers right-aligned, and the status line gives the row count.
- R2. More than 100 rows shows `100+` and says the preview holds the first 100.
- R3. A parameter is prompted for on Run, and its value is offered again in the same session.
- R4. A design error is shown in place of results.
- R5. Any change to the design clears the results and says the query changed.
- R6. Ctrl+Enter runs the query.
- R7. A results column is resized at its header's edge, by dragging or with the arrow keys, and keeps its width when the query runs again, also after a run with no rows. Other keys, clicks and the right button leave it.
- R8. *Run query* while a query runs cancels it.
- R9. *Run query* while the SQL is being edited runs the edited SQL; with no fields, it says to add some.
- R10. An empty value shows as a grey NULL; one row is "1 row"; no rows says "No matching rows".
- R11. Replaced by L4 (2026-12-13): Design, SQL and Datasheet views replace one another.
- R12. A run starts on a page the browser gives no random UUIDs, as over plain HTTP.
- R13. Run asks for parameters one at a time. A value the database refuses is reported and asked for again, and the query runs again; Cancel stops the run, also then; OK with nothing typed gives NULL; a run refused for another reason asks for nothing again.
- R14. A parameter alone in a Field cell outputs the value entered, as text unless the Parameters dialog declares its type.

**Saving and opening queries** (`SavingTest`)

- Q1. The first save asks for a name, offering the query's own if it has been given one; an empty name is refused, and Enter saves. The query is then listed and highlighted.
- Q2. Opening a saved query restores its design and card positions.
- Q3. Unsaved changes ask before a new query, with *Cancel*, *Discard & continue* and *Save & continue*; *Save & continue* saves first (asking for a name if the query has none), then goes on.
- Q4. If a newer version was saved elsewhere, Save offers to open it or save a copy; nothing is overwritten. *Open newer version* opens it.
- Q5. A field or table that changed in the database since the query was saved is marked when it opens, with the reason: a field gone, a field whose type changed, or a table gone.
- Q6. The Description property is saved with the query.
- Q7. Ctrl+S saves a new version of an open query; *History* lists the versions. A version picked there opens, says so, and is restored as the newest version when saved.
- Q8. Ctrl+S or *Save* while the SQL is being edited saves the edited SQL.
- Q9. A SQL-only query is saved, and opens again as SQL only; if its SQL no longer reads, it opens as SQL only with the reason.
- Q10. Save says why it cannot save: there are no fields, or there are marked problems.
- Q11. A save or a first save the server refuses is reported, and the query stays as it was.
- Q12. Unavailable saved queries and versions report an error and leave the current design intact. While Version History loads, its button shows progress and prevents duplicate requests. Leaving Query info dismisses pending history results. If opening a version fails, the user can retry from Query info.
- Q13. Leaving the page with unsaved changes asks first.
- Q14. Clicking the saved query list outside a query opens nothing.
- Q15. A query saved while its SQL is being edited stays in SQL view, and opens again in SQL view with the editor on its SQL; saved from the design, it opens in the design, as Access queries reopen in the view they were saved in.

**Project files**

- F1. File › New project starts an empty library. Save 42, edit to 73 and save the project. Save As a separate project, change to 95 and save again. Reopen both downloads and run them. The original returns 73 with two versions and the copy returns 95 with three.
- F2. After forgetting a personal SQLite target, reconnect the original file and run a dependent saved query. A failure on the final restore leaves neither a registered connection nor a partial workspace. Retry through the file picker.
- F3. Reopen a project with SQLite and PostgreSQL, restoring options and reconnecting without a stored password. Re-enter the password and verify the saved PostgreSQL query returns 101.
- F4. Saving a standalone library as a project preserves the original. Failed import and export leave the current design open.
- F5. Open the Northstar project through the file picker, run it, save with Ctrl+S and reopen it from Recent projects.
- F6. An unavailable target, failed catalog read or failed restore leaves the previous design available.
- F7. With browser history storage blocked, Save still downloads the project and reports that recent projects are unavailable. Closing asks for confirmation. Escape keeps the project open.
- F8. A malformed project and cancelling Close leave the project open. Explicit discard returns to the start screen. Cancel new project returns to Get started before a database is chosen.

**Keyboard and accessibility** (`KeyboardTest`)

- K1. In Design view, F6 moves the focus between the upper pane and the grid, Shift+F6 too; each pane gets back the element that last had focus in it. With no cards, F6 goes to the upper pane itself; from outside the panes, Shift+F6 goes to the grid. In SQL view and Datasheet view F6 does nothing.
- K2. The borders of the upper pane and the grid have at least 4.5:1 contrast against the page and against the panel.
- K3. The grid's lines have at least 4:1 contrast against the cells.
- K4. A table card's border has at least 4.5:1 contrast against the canvas, its header and field lines 4:1 against the card, its header at least 1.3:1 against the field list, and its title 4.5:1 against the header.
- K5. In the grid, F2 switches between editing and moving between cells; while moving, the arrow keys go to the neighbouring cell (skipping rows with nothing to edit), a key with nowhere to go leaves the selection, and typing replaces the text. Tab moves along a row and on to the next, Shift+Tab back, from the last cell to the empty column's Field cell; Ctrl+Space selects the column.
- K6. All text, placeholders included, has at least 4.5:1 contrast against what it is drawn on (3:1 when large), in the design, the results, the property sheet and the dialogs (WCAG 1.4.3). The text of a disabled control is exempt, and so are marks hidden from assistive technology as decoration.
- K7. No control is inside another: a card's *Remove* button is beside its header, not in it, so each is reached and named on its own (WCAG 4.1.2).
- K8. Every place Tab reaches shows a focus ring (WCAG 2.4.7).
- K9. At 320 px wide, the width of a 1280 px window zoomed to 400%, the page needs no sideways scroll: the Navigation Pane, the title bar and the ribbon wrap above the query window, and the canvas, the grid and the results scroll inside their panels, as content laid out in two dimensions (WCAG 1.4.10).
- K10. The border of each text box, list and search box, the grip of each bar that resizes a panel, and the ring round a focused grid cell have at least 3:1 contrast against what they are drawn on (WCAG 1.4.11).
- K11. A message at the foot of the page stays until the next key or click, as Access's message boxes stay until answered; it does not go on a timer (WCAG 2.2.1). It is announced as a status (WCAG 4.1.3).
- K12. Ctrl+Up and Ctrl+Down go to the first and last row of the grid column, whether editing or moving between cells. In a grid list, a letter chooses the next item that starts with it, each key on its own: *d* then *a* in Sort gives Descending, then Ascending.
- K13. Insert in a text box switches typing to overtype and back, as in Access, and the status bar says *Overtype* while it is on. A typed character replaces the one after the cursor, never past the end of a line; at the end it is added; Ctrl+Z undoes it. Shift+Insert and Ctrl+Insert keep their meaning (paste and copy).

**Layout** (`LayoutTest`)

- L1. One split bar between the upper pane and the grid moves space between them, by dragging or with the Up and Down arrow keys; other keys and the right button leave it. The size is kept for the next visit.
- L2. The grid's columns sit side by side, none overlapping the next, in a normal window (1440 px) and a wide one (1920 px).
- L3. The workspace is Access's: a title bar with Save and the connection's name; a ribbon whose *Query Design* tab has the groups Results, Query Type, Query Setup and Show/Hide in that order, holding Access's commands; the Navigation Pane on the left; the query window under a tab with the query's name; a status bar along the bottom. The page itself never scrolls at 1440 × 900.
- L4. Design view, SQL view and Datasheet view replace one another in the query window, chosen from the View button's list, from the status bar's view buttons or with the upper pane's shortcut menu; Run shows Datasheet view as the run starts, and a run that ends after the user has gone back to Design view fills Datasheet view in without taking them there. Design view has the upper and lower panes, one split bar between them, and no headings or captions.
- L5. The grid is Access's: row labels ending in a colon, right-aligned; a blank selector bar over each column, which selects it; empty cells blank, Sort included; the Show box centred; empty columns to the grid's right edge; no Alias row (`Name: expression` in the Field cell names a column, and stays there) and no *Add field* button.
- L6. A field list is Access's: a title bar with the source's name, centred, `*`, then the field names with a key beside primary keys, and no close button, icon, type badge or dot. Join lines have no label; a join a foreign key backs shows *1* at the key's end and *∞* at the other, and one no foreign key backs shows neither.
- L7. Add Tables and the Property Sheet dock at the right of the query window, below the ribbon, and the window narrows to make room. Add Tables stays open while the design is worked on, a source can be dragged from it into the upper pane, and Esc in it closes it. The Property Sheet says what is selected (*Selection type*), shows that selection's properties only, each name on the left of its value, and explains the focused property in the status bar.
- L8. The Navigation Pane's *Tables* and *Queries* groups fold up at their headers; « shuts the pane to a narrow bar labelled *Navigation Pane*, the query window widening, and opens it again, and a shut pane stays shut on the next visit. Its rows are an icon and a name, and a saved query is dragged from it into the upper pane to be a source.
- L9. The ribbon has Access's tabs: *File*, *Home*, *Create*, *External Data*, *Database Tools* and *Query Design*, chosen when a query is open. Each holds the Access groups whose commands Query Studio carries out: Home's Views (View), Clipboard (Paste, Cut, Copy, on the text box last used) and Records (Refresh All, Save); Create's Queries (Query Design, a new query); External Data's Export (SQL File); Database Tools' Relationships (the foreign keys between the query's tables, read-only). Clicking a tab shows its commands; Left and Right move between tabs.
- L10. *File* dismisses the idle demo chooser and opens *Query info* with the query's name, database, description and save status. *Open* shows databases and saved queries. *Close database* returns to the start card. *Options* opens the defaults for new queries. Back or Esc returns focus to the opener. The quick guide is the title bar's *?*.
  - *New query* names the current database and offers Design view or SQL view. Cancel leaves the current work intact. Choosing a view checks for unsaved work before starting the new query, then focuses Add Tables or the SQL editor.
  - *Save query* waits for pending SQL edits. It asks for a nonblank name on first save and creates a version on later saves. Version History appears after the first save. Reopening after a reload must run the latest saved query.
  - On an empty query, Save offers Add tables or Write SQL. When a design needs a field, Choose fields returns to the canvas. When SQL is incomplete, Edit SQL returns to the existing text.
- L11. The View button is split, as Access's: clicking it switches between Design view and Datasheet view, and its arrow lists the views.
- L12. The Property Sheet has tabs, as Access's: *General* always, and *Lookup* for a field, holding Display Control (Text Box; the preview is read-only). Add Tables has Access's *Links* tab, which says the connection has no linked tables.
- L13. The grid shows empty rows below *or:*, unlabelled, as Access's does; criteria typed into any of them are another alternative, and the rows in between stay empty.
- L14. In the Navigation Pane a click selects a table, and a double-click or Enter opens it, as in Access: read-only, its first 100 rows in Datasheet view, under its own document tab beside the query's, which closes with its ×. Tables are added to the query by dragging them onto the upper pane or from Add Tables.

**The Unify-styled page** (`unifyui`: `UnifyStyleTest`, and the Access page's checklist, run against `/unify.html`; U1–U9 were met by the page before U10 and are kept as its history)

- U1. `/unify.html` is the earlier layout (sidebar, top bar, toolbar, the output panel's SQL and Results tabs) in Unify's styling: its navy rail, blue accent, soft page, Inter and Cascadia Code, and its brand; the page at `/` keeps Access's layout.
- U2. The Unify page's shortcut menus are the Access page's, item for item, less the document tabs: separators, keys, greyed items, submenus and Totals and Table Names marked when on, on the upper pane, join lines, cards and their fields, grid cells, properties, the SQL, and the sidebar's tables, saved queries, headings and empty part.
- U3. A saved query is renamed in place and deleted from its sidebar menu, as on the Access page.
- U4. The results' cells, column headings, row numbers and empty part have the Access page's menus; Copy, Field Width with Best Fit, Hide Fields and Unhide Fields work.
- U5. A join line a foreign key backs shows *1* and *∞*; *Relationships…* lists the foreign keys between the query's tables.
- U6. The grid takes `Name: expression` in the Field cell and has no Alias row; a cell's menu moves its column; nine criteria rows show, only the first two labelled, and criteria in an empty one are another alternative.
- U7. A click selects a table in the sidebar and its ✓ or + adds it; a double-click or Enter shows its first 100 rows, read-only, in the Results tab.
- U8. The property sheet says what is selected and shows only its properties.
- U9. The sidebar's *Tables* and *Saved queries* headings fold their groups up and out, as the Unify project's catalogue groups do: a click, Enter or Space on the heading folds the whole group (the table search with it), and a chevron after the count points down when it is open and right when it is folded. (Asked for 2026-12-13.)
- U10. `/unify.html` has the Access page's layout, point for point (title bar, ribbon and Backstage; Navigation Pane; the query window's views, document tabs and status bar; Add Tables and the Property Sheet docked; Access's field lists, join lines and grid), in Unify's styling: the rail for the title bar and the Navigation Pane, the soft page, Run and the chosen ribbon tab in blue, Inter and Cascadia Code, the Unify brand, the chevron on the groups, and no violet. (Asked for 2026-12-13.)
- U11. The Unify page's logo and icon are the Unify project's (its ui-mockup's brand): the mark, a teal U (`#71d9c9`) with a white inner stroke, and "unify" in white at weight 650, at the title bar's left, with Query Studio's name in the title; on the start screen the same logo on Unify's navy; and the mark on navy as the tab's icon. (Asked for 2026-12-14.)

**Shortcut menus** (`MenuTest`)

- M1. A menu shows Access's separators and shortcut keys, and greys what Query Studio cannot do: the arrow keys pass greyed items, and a greyed item does nothing when clicked. A submenu (▸) opens with Right or a click and closes with Left or Esc.
- M2. The upper pane's, a join line's, a card's and a grid cell's menus have Access's items in Access's order, and each command does what Access's does, as the table in *Shortcut menus* says.
- M3. A property on the Property Sheet, SQL view's text, and the query's and a table's document tabs have Access's menus.
- M4. The datasheet's empty part, a cell, a column heading and a row's number have Access's menus; Copy, Field Width, Hide Fields and Unhide Fields work on the preview.
- M5. A table, a saved query, a group's header and the empty part of the Navigation Pane have Access's menus.
- M6. A saved query is renamed in place and deleted from its menu, as in Access; the grid's menu marks Totals and Table Names when they are on, and a document tab's menu has Access's groups.


**Automated demo** (`DemoTest` on each database and `DemoSafetyTest` with multiple connections, on both pages)

- D1. Every scenario passes its checks, and afterwards the designer is as it was: the open query with its unsaved changes, the options, the Navigation Pane and the parameter values. No query the demo saved remains. (Asked for 2026-12-14.)
- D2. *Run demo* in the title bar opens the panel with every scenario ticked. All and None change the ticks, Run with none ticked asks for one, and the panel minimises and closes.
- D3. Pause holds the demo and Resume continues it; keys outside the panel do nothing while it runs, and keys in it work; Stop ends it, marking the scenario stopped; Run and Close do nothing while it runs.
- D4. The start screen has no demo link. A programmatic demo run from that screen returns there.
- D5. Without the Northstar sample, the demo says so and does not start.
- D6. While a query of the user's runs, the demo asks them to wait for it and does not start.
- D7. A step that fails ends its scenario with the reason, a check that fails or throws shows ✗ with its reason, and a query the scenario saved is deleted.
- D8. Query results stay on screen long enough to read, with the caption saying what they are. (Asked for 2026-12-14.)
- D9. Every query a scenario builds in the designer is shown in SQL view before it runs: the SQL of the finished design, checked against what the design asks for and held on screen with the caption saying what it does. Run is pressed from SQL view. (Asked for 2026-12-17.)
- D10. *Choose a crosstab's columns* shows G35's Column Headings: empty with the headings in the data greyed, filled from the data, then typed, with the SQL and the results having only the typed columns, in their order. (Asked for 2026-12-17.)
- D11. Rename, Delete and cleanup act only on IDs returned by the current tour's own successful creates. A same-name query and an independent save during Pause survive.
- D12. The raw SQL draft, validation message, search, active view, table tabs and query preview survive the demo even if the original database can no longer be opened.
- D13. If Northstar cannot open, the tour stops before sending a preview to another connection. The results explain how to retry.
- D14. The Products check waits for its new active table tab and visible rows.
- D15. Neither the start card nor File › Open lists sample shortcuts. The walkthrough selects samples through the Open database dialog. Cancel retains the edit and search. Save & continue switches to the second sample with an empty grid and a cleared search. With a single sample, choosing it retains the search, then the demo closes and reopens it. In both cases the tour reopens the saved query on Northstar and verifies the edit without changing the user's remembered database.
- D16. Stop during a demo save waits for the create response before cleanup.
- D17. A rejected cleanup reports the affected query ID, marks the summary as failed and releases the designer.
- D18. The new walkthroughs have observable checks and leave the saved query list intact.
- D19. A pending user save keeps the demo from starting. An edit still on its way does not: the demo waits for it and brings it back afterwards.
- D20. Stop during sample setup releases the designer immediately and a late catalog response cannot replace it.
- D21. Pause and Stop remain accessible during a parameter prompt. Stopping restores the selected field's property sheet.
- D22. A clean demo query cannot suppress the leave-page warning for the user's unsaved design.
- D23. Slow answers to grid edits do not fail a step. Checks that follow an edit wait until it shows.

**Not yet in the checklist:** [open queries in tabs](#open-queries-in-tabs) (T1–T14, planned), sharing (deferred until there are other users) and a WCAG 2.1 AA audit.
