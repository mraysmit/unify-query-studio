# Access query designer reference

2026-11-28 · Exported from the "Access reference" tab of the [claude.ai technical design document](https://claude.ai/artifact/79H6vGBVuQNCb1gPdFS71T). Used by the [technical design](technical-design.md) and the [UI concept specification](ui-concept-specification.md).

Query Studio copies the Microsoft Access query designer's workflow, so this document records how Access actually behaves, with the SQL it writes.

**Scope (decided 2026-11-28):** Query Studio does not support Microsoft Access SQL. Cells hold standard SQL, and results are what the target database returns. The parts of this reference about Access SQL syntax and semantics (criteria cell syntax, `"text"`, `#dates#`, case-insensitive comparison, Top Values ties) are kept as background only. The designer behaviour (joins, the Total row, criteria rows, naming, Design view and SQL view) is still followed. Facts come from Microsoft documentation and Access MVP sources opened on 2026-11-28; anything marked *unverified* was not confirmed by an opened page.

**Read from Access itself (2026-12-12).** Microsoft Access (Microsoft 365) is installed on the development machine. Its shortcut menus are command bars, read through Access's COM object model (`Access.Application`, `CommandBars`) with Access hidden: the upper pane, field list, join line and grid menus below are what Access holds, not what a book recalls. Two facts could not be read that way and stay *unverified*. Ctrl+F2: no menu item shows it as its shortcut (Delete shows Del), which does not prove the key does nothing. The Return box's list: the Top Values combo box is empty outside an open query window. Whether the Table row limits the Field drop-down needs the window itself and is *unverified* too.

## Data sources and joins

| Behaviour | What Access does | Source |
| --- | --- | --- |
| Sources | Tables and saved queries can be added, alone or together, and joined the same way | [Join tables and queries](https://support.microsoft.com/en-us/office/join-tables-and-queries-3f5838bd-24a0-4832-9bc1-07061a1478f6) |
| Same table twice | Second instance is named `Employees_1`; SQL `Employees AS Employees_1`; renamed through the field list's Alias property | [Create a simple select query](https://support.microsoft.com/en-us/access/create-a-simple-select-query), [Query properties](https://learn.microsoft.com/en-us/previous-versions/troubleshoot/microsoft-365/microsoft-365-apps/access/how-to-change-query-properties) |
| Automatic joins | One join per defined relationship, using the relationship's join type; inner otherwise | [Create a simple select query](https://support.microsoft.com/en-us/access/create-a-simple-select-query) |
| AutoJoin option | Without relationships, an inner join when two tables share a field of the same name and data type and one side is a primary key; never between queries; new queries only. Sources differ on "same name" vs "compatible type" | [Object designer settings](https://support.microsoft.com/en-us/access/customize-design-settings-for-objects-in-your-database) |
| Creating a join | Drag a field onto another source's field; creates an inner join. The table dragged from is the left table in Join Properties | [Video: outer joins](https://support.microsoft.com/en-us/access/training/video-create-queries-with-outer-joins) |
| No join line | Cross product (`FROM A, B`), with no warning | [Join tables and queries](https://support.microsoft.com/en-us/office/join-tables-and-queries-3f5838bd-24a0-4832-9bc1-07061a1478f6) |
| Join Properties | Double-click the line. 1: "Only include rows where the joined fields from both tables are equal." 2: "Include ALL records from 'Customers' and only those records from 'Orders' where the joined fields are equal." 3: the reverse | [Edit a relationship](https://support.microsoft.com/en-us/access/create-edit-or-delete-a-relationship) |
| Arrow | Points to the side that shows only matching rows | [Edit a relationship](https://support.microsoft.com/en-us/access/create-edit-or-delete-a-relationship) |
| Compound joins | Several lines between two tables; SQL `ON (a = b) AND (c = d)`. Extra grouping parentheses stop Design view opening it | [KB 207868](https://ftp.zx.net.nz/pub/archive/ftp.microsoft.com/MISC/KB/en-us/207/868.HTM) |
| Nesting | Outer joins may nest inside inner joins, not the reverse; SQL uses parentheses | [Perform joins using Access SQL](https://learn.microsoft.com/en-us/office/vba/access/concepts/structured-query-language/perform-joins-using-access-sql) |
| Ambiguous outer joins | Error when an outer join points toward an inner join, or two outer joins point toward each other: "The SQL statement could not be executed because it contains ambiguous outer joins. To force one of the joins to be performed first, create a separate query that performs the first join and then include that query in your SQL statement." | [Video: ambiguous outer join](https://support.microsoft.com/en-au/office/video-fix-the-ambiguous-outer-join-error-c36948dc-c481-48c6-809d-38427e9ffdd7) |
| Unequal joins | Not supported in Design view; SQL view only. Message: "Microsoft Access can't represent the join expression … in Design view." | [Join tables and queries](https://support.microsoft.com/en-us/office/join-tables-and-queries-3f5838bd-24a0-4832-9bc1-07061a1478f6) |
| Full outer joins | Not supported; a UNION of a LEFT and a RIGHT join instead | [Join tables and queries](https://support.microsoft.com/en-us/office/join-tables-and-queries-3f5838bd-24a0-4832-9bc1-07061a1478f6) |

## Design grid

- **Rows:** Field, Table, Total (only with Totals on), Sort, Show, Criteria, or, and further rows. Insert Rows and Delete Rows add or remove criteria rows; no maximum is documented.
- **Combining criteria:** AND across a row, OR between rows. A condition that applies to every alternative is repeated on every row. Access writes heavy parentheses: `WHERE (((T.ID)=1) AND ((T.Name)="John")) OR (((T.ID)=2));`
- **Show off:** the field is left out of SELECT but still used in WHERE and ORDER BY. Access 2003 help says hidden fields move to the rightmost columns when the query closes, and a hidden field with no sort or criteria is dropped (*unverified* for current versions).
- **Field row:** `Alias: expression` becomes `expression AS Alias`; without an alias Access names it `Expr1`.
- **Asterisk:** `Table.*` is equivalent to Output All Fields. Sorting, criteria or totals on it are refused (errors 2322, 2323, 2324); add the field separately with Show off.
- **Sort:** priority runs left to right across the grid; hidden columns can sort.
- **Limits:** 1,024 characters per cell, 99 ANDs in a WHERE or HAVING clause, about 64,000 characters of SQL, 255 output fields ([Access specifications](https://support.microsoft.com/en-us/office/access-specifications-0cf3c66f-9cf2-4e32-9568-98c1025bb47c)).

## Totals row

Turning Totals on sets every column to Group By. Criteria under a Group By column go into HAVING; to filter rows before grouping, the field is added again with Total set to Where.

| Total | SQL Access writes | Criteria go to | Notes |
| --- | --- | --- | --- |
| Group By | Column in SELECT and GROUP BY | HAVING | |
| Sum, Avg, Min, Max, Count, StDev, Var | `Sum(T.F) AS SumOfF` | HAVING, on the aggregate | Default name is function + `Of` + field |
| First, Last | `First(T.F) AS FirstOfF` | HAVING | Arbitrary: a row from the group in stored order; the query's sort does not control it (see below) |
| Expression | The expression as written, not grouped | HAVING (*unverified*) | Used for expressions that already contain aggregates; Access turns Sum on a calculated field into Expression when the query is reopened |
| Where | Field in WHERE only, not in SELECT or GROUP BY | WHERE | Show must be off: error 2320 otherwise |

```sql
SELECT States.Region, Count(States.Region) AS CountOfRegion
FROM States
WHERE (((States.AreaSqrMiles)>=50000))
GROUP BY States.Region
HAVING (((States.Region) Like "*south*"));
```

**Criteria rows that mix Where and grouped columns.** Access sends each cell to WHERE or HAVING by its column's Total, then ORs each clause across the rows on its own: rows *(W1, H1)* and *(W2, H2)* become `WHERE W1 OR W2 … HAVING H1 OR H2`, not `(W1 AND H1) OR (W2 AND H2)`. The row pairing is lost without a warning. Reopened in Design view, WHERE's and HAVING's disjuncts are laid out independently, each from the first criteria row. Not documented by Microsoft; shown by the SQL Access generated in [Microsoft Q&A 5230684](https://learn.microsoft.com/en-us/answers/questions/5230684/query-criteria-is-being-moved-combined-into-one-li). Microsoft's "Sum data" page names the three kinds of criteria (exclude records before totalling, ignore groups, hide totals after) but says nothing about several rows.

**First and Last.** "Return a field value from the first or last record in the result set returned by a query … Because records are usually returned in no particular order (unless the query includes an ORDER BY clause), the records returned by these functions will be arbitrary" ([First, Last functions](https://learn.microsoft.com/en-us/office/vba/access/concepts/miscellaneous/first-last-functions-microsoft-access-sql)). Nothing is documented per group. In a totals query the ORDER BY sorts the grouped result, not the rows inside a group, so it does not decide First or Last ([Codekabinett](https://codekabinett.com/rdumps.php?Lang=2&targetDoc=dfirst-dlast-sorted-result-set)); KB Q109380 says DFirst/DLast "ignore sort orders and indexes, even Primary Keys … This behavior is by design" ([mirror](https://techshelps.github.io/MSDN/KB/Source/access/q109380.htm)). Experts recommend Min/Max, or a TOP 1 subquery with an ORDER BY, instead. Access writes `First(MyTable.Buyer) AS FirstOfBuyer`.

Sources: [Sum data by using a query](https://support.microsoft.com/en-us/access/sum-data-by-using-a-query), [FunctionX lesson 45](https://www.functionx.com/access/Lesson45.htm), [Allen Browne, common query hurdles](http://allenbrowne.com/QueryPerfIssue.html), [FMS Access error list](https://www.fmsinc.com/microsoftaccess/errors/ErrorNumberAccess2007-2000.pdf).

## Criteria cells

- **Implied operand:** the column is the left operand; a bare value means equality. Forms include `<100`, `Not "Mexico"`, `Like "*Korea*"`, `Between 50 And 100` (inclusive, either order), `In("France","China")`, `Is Null`, `"" Or Is Null`.
- **Full expressions:** a cell may name other fields (`Len([CountryRegion]) > 10`), call functions (`Date()`, `DateAdd`, `Year`), use domain aggregates and subqueries (`>(SELECT AVG([UnitPrice]) FROM [Products])`).
- **Normalisation when the cell is left:** quotes added around text (`Paris` → `"Paris"`); `#` added around recognised dates; `*t*` becomes `Like "*t*"`; keywords capitalised (`and` → `And`); brackets added around field names; a leading `=` removed; `1` or `-1` becomes `True` and `0` becomes `False` on Yes/No fields.
- **Literals:** text in double quotes in the grid; dates in `#…#`, entered in local format in the grid but written `#m/d/yyyy#` in SQL; `True`, `False`, `Yes`, `No`; `""` for a zero-length string; `Is Null` for missing values.
- **Wildcards depend on the database's mode:** ANSI-89 (default) uses `* ? # [ ] !`; ANSI-92 ("SQL Server Compatible Syntax") uses `% _ [ ] ^`. A database uses one or the other, never both.
- **Case:** text comparisons are case-insensitive in the Access engine.
- **Parameters:** `[Enter start date:]` in a cell prompts when the query runs; types are declared in the Query Parameters dialog, written as a `PARAMETERS` clause. Any name Access cannot resolve becomes a parameter prompt.
- **Errors:** syntax errors such as "The expression you entered contains invalid syntax…"; "Data type mismatch in criteria expression" appears when the query runs. Some wrong criteria raise no error (`>3/31/13<7/1/13` returns every date).

Sources: [Examples of query criteria](https://support.microsoft.com/en-us/office/examples-of-query-criteria-3197228c-8684-4552-ac03-aba746fb29d8), [Query criteria part 2](https://support.microsoft.com/en-us/access/query-criteria-part-2-like-what), [Guide to expression syntax](https://support.microsoft.com/en-us/access/guide-to-expression-syntax), [Wildcard reference](https://support.microsoft.com/en-us/office/access-wildcard-character-reference-af00c501-7972-40ee-8889-e18abaad12d1), [Use parameters](https://support.microsoft.com/topic/c2806d3d-d500-45a8-8507-ec6af351b6ed), [KB 244693](https://ftp.zx.net.nz/pub/archive/ftp.microsoft.com/MISC/KB/en-us/244/693.HTM), [Special-character errors](https://learn.microsoft.com/en-us/office/troubleshoot/access/error-using-special-characters).

## Query properties (select queries)

| Property | SQL | Behaviour |
| --- | --- | --- |
| Unique Values | `SELECT DISTINCT` | Distinct over shown fields; results read-only |
| Unique Records | `SELECT DISTINCTROW` | Distinct over whole source rows; only with several tables; mutually exclusive with Unique Values |
| Top Values | `TOP n` or `TOP n PERCENT` | Rows tied with the last row are also returned (see below); also set by the Return box |
| Output All Fields | Equivalent to `*` | Grid only needs sort and criteria columns |
| Recordset Type, Record Locks, ODBC Timeout, Max Records, Filter, Order By | None | Run-time or datasheet behaviour |

**Top Values in detail.** What the documentation states, and what it leaves open:

- **Ties:** "If you specify that a specific number of records be returned, all records with values that match the value in the last record are also returned" (TopValues property). "The TOP predicate does not choose between equal values … if the twenty-fifth and twenty-sixth highest grade point averages are the same, the query will return 26 records" (TOP predicate).
- **No sort:** "If you don't include the ORDER BY clause, the query will return an arbitrary set of 25 records" (TOP predicate).
- **Totals queries:** the selection "is based on the *entire* output set, even if the query uses the GROUP BY clause"; there is no "top 5 within each group" (Jet Programmer's Guide).
- **The value:** "The value that follows TOP must be an unsigned Integer" (TOP predicate); the property is "an Integer value … or a number followed by a percent sign (%)". No range is stated.
- **Not documented:** how `n PERCENT` becomes a row count (rounded up, down or to nearest), whether ties apply to percentages, and whether ties are judged on every sort field or only the leftmost. Query Studio judges ties on every sort field (the whole ORDER BY), which is how "the value in the last record" reads when there are several sort fields.

Sources: [ALL, DISTINCT, DISTINCTROW, TOP predicates](https://learn.microsoft.com/en-us/office/vba/access/Concepts/Structured-Query-Language/all-distinct-distinctrow-top-predicates-microsoft-access-sql), [Jet Programmer's Guide: TOP N and TOP N PERCENT](https://techshelps.github.io/MSDN/DNJET/html/c4_body_21.htm) (mirror).

Sources: [UniqueValues](https://learn.microsoft.com/en-us/office/vba/access/concepts/miscellaneous/uniquevalues-property), [UniqueRecords](https://learn.microsoft.com/en-us/office/vba/access/concepts/miscellaneous/uniquerecords-property), [TopValues](https://learn.microsoft.com/office/vba/access/concepts/miscellaneous/topvalues-property), [OutputAllFields](https://learn.microsoft.com/en-us/office/vba/access/concepts/miscellaneous/outputallfields-property).

## Shortcut menus and designer controls

Checked on 2026-12-12 for the planned items in the UI concept specification. The context menus are thinly documented, so each row says what a source confirms and what does not come from one. *Dummies* is Ken Cook, *Microsoft Access 2019 for Dummies* (Wiley, 2019); page numbers are the book's own.

| Behaviour | What Access does | Source |
| --- | --- | --- |
| Join line menu | Right-click a join line to get *Delete*, which removes the join from this query only, not the table relationship, and *Join Properties*: "right-click the join (the line connecting the two tables) and choose Join Properties from the menu that appears" (*Dummies* p. 367). Double-clicking the line also opens Join Properties; "If you miss the join line, nothing happens" (*Dummies* p. 249) | [LinkedIn Learning: Access 2019 Queries, Work with joins](https://www.linkedin.com/learning/access-2019-queries/work-with-joins), [Join tables and queries](https://support.microsoft.com/en-us/access/join-tables-and-queries) |
| Upper pane menu | Right-click an empty part of the query design window, then click Properties to open the query's property sheet. *Read from Access (2026-12-12):* the menu (command bar `Query`) holds *SQL View*, *Datasheet View*, *Show Table…*, *Parameters…*, *Query Type*, *SQL Specific*, *Relationships…*, *Properties…* and *Close*. With the property sheet open (its button is in the Show/Hide group), clicking "the gray area between the field lists" shows Query Properties (*Dummies* p. 366) | [How to change query properties (KB 304356)](https://learn.microsoft.com/office/troubleshoot/access/how-to-change-query-properties) |
| Grid menu | Right-click a Field cell to get Zoom; right-click any grid cell and click Properties to open the property sheet. *Read from Access (2026-12-12):* the menu (command bar `Query DesignGrid`) holds *Totals*, *Table Names*, *Cut*, *Copy*, *Paste*, *Build…*, *Zoom…* and *Properties…* (and, for East Asian text, *Reconvert* and *Hangul Hanja Conversion…*) | [Create a simple select query](https://support.microsoft.com/en-us/access/create-a-simple-select-query), [KB 304356](https://learn.microsoft.com/office/troubleshoot/access/how-to-change-query-properties) |
| Field list menu | *Read from Access (2026-12-12):* the menu (command bar `Query DesignFieldList`) holds *Open*, *Design View*, *Size to Fit*, *Remove Table* and *Properties…*. The join line menu (`Query Design Join`) holds *Join Properties* and *Delete*, whose shortcut is Del | Access |
| Field list Alias | A field list's Alias property gives a source "a custom name … when you use the same table or query more than once"; set from the property sheet with the field list selected. One user reported it not working in Access 2019 | [KB 304356](https://learn.microsoft.com/office/troubleshoot/access/how-to-change-query-properties), [Tech Community: table alias in Access 2019](https://techcommunity.microsoft.com/t5/access/table-alias-in-access-2019/m-p/1365729) |
| Removing a table | Click the field list's title bar ("The little * at the top of the table's Field list will highlight, indicating that the entire Table List window is selected") and press Delete (*Dummies* p. 230) | [York: query essentials](https://subjectguides.york.ac.uk/access/query-essentials), [Keyboard shortcuts](https://support.microsoft.com/en-us/office/keyboard-shortcuts-for-access-70a673e4-4f7b-4300-b8e5-3320fa6606e2) |
| Field lists | Can be resized to show more fields | [York: query essentials](https://subjectguides.york.ac.uk/access/query-essentials) |
| Selecting fields | Double-click a field list's title to select all its fields for dragging. The keyboard page's diagram pane uses Shift to extend a selection and Ctrl to toggle an item. In the query designer, Ctrl-click and Shift-click select fields that are then dragged together (*Inside Out* p. 224, below) | [Create a simple select query](https://support.microsoft.com/en-us/access/create-a-simple-select-query), [Keyboard shortcuts](https://support.microsoft.com/en-us/office/keyboard-shortcuts-for-access-70a673e4-4f7b-4300-b8e5-3320fa6606e2) |
| Show Table | Double-click a source to add it, or select it and choose Add | [Create a simple select query](https://support.microsoft.com/en-us/access/create-a-simple-select-query) |
| Grid columns | Select a column by clicking the thin bar at its top (the pointer becomes a black arrow), or with Ctrl+Space. Drag the selected bar to move the column; a black bar shows where it will land (*Dummies* p. 232). Drag the right edge of the bar to widen the column, or double-click the edge "to fit the width to just the right size" (*Dummies* pp. 257–258). *Delete Columns* on the ribbon removes the selected column (*Dummies* p. 229). Insert Columns adds a column before the selected one (*Inside Out* p. 283, below; one Microsoft Q&A user reports the ribbon button doing nothing) | [York: query essentials](https://subjectguides.york.ac.uk/access/query-essentials), [Keyboard shortcuts](https://support.microsoft.com/en-us/office/keyboard-shortcuts-for-access-70a673e4-4f7b-4300-b8e5-3320fa6606e2), [Q&A: Insert Columns](https://learn.microsoft.com/en-us/answers/questions/5069946/access-365-query-command-insert-columns-isnt-worki) |
| Sort priority | "The sorting is applied from left to right, so you may have to reorder the fields"; also *Dummies* p. 232 and *Inside Out* p. 248 | [York: query essentials](https://subjectguides.york.ac.uk/access/query-essentials) |
| Field and Table rows | Dragging a field fills the Table row. In the same grid used by Advanced Filter/Sort, the Field cell's down arrow opens "a drop-down menu [that] lists all the fields in your table" (*Dummies* p. 216). Double-clicking the `*` at the top of a field list adds it to the grid (*Dummies* p. 277). That the Table row limits the Field list is *unverified* | *Dummies* |
| Sort cell | A drop-down of Ascending and Descending; typing "a" or "d" fills it in (*Dummies* p. 217, Advanced Filter/Sort grid) | *Dummies* |
| Total row | The Totals button (Σ, Show/Hide group) adds the row "between the Table and Sort rows", and fills it with Group By for every field already in the query (*Dummies* p. 245) | *Dummies* |
| Top Values | The Return box in the Query Setup group takes a choice from its list or a typed number, or a percentage: "the top 5 percent, which returns the top 2 out of 40". It works on the leftmost sorted column (*Dummies* pp. 252–253). How a percentage that does not divide evenly is rounded is not stated | *Dummies* |
| Zoom | Shift+F2 opens the Zoom box; "You can even change the font and size in Zoom for easier viewing" (*Dummies* p. 258) | [Create a simple select query](https://support.microsoft.com/en-us/access/create-a-simple-select-query) |
| Builder | The Builder button is in the Query Setup group of the Design tab. Expression Builder has the expression in a large text box at the top, and three lists below that work together. *Expression Elements* is a tree of the database's tables and queries (and forms and reports), then Functions, Constants, Operators and Common Expressions. *Expression Categories* lists what the chosen element holds, such as a table's fields or the operator groups Arithmetic, Comparison, Logical and String. *Expression Values* lists the items in the chosen category. Double-clicking a category or value inserts it; the top box can also be typed in (*Dummies* pp. 264–266). Ctrl+F2 is *unverified* | [Video: Create basic queries](https://support.microsoft.com/en-gb/access/training/video-create-basic-queries) |
| Grid keys | F2 switches between editing and cell selection; Tab moves between cells; Shift+F10 or the Menu key opens the shortcut menu; Ctrl+Space selects a column; Ctrl+Up and Ctrl+Down go to the first and last row; F4 opens the property sheet; F6 switches panes. Insert toggles between insert and overtype in a cell; it does not insert rows. Shift+F2 (Zoom) is not on this page; the books confirm it | [Keyboard shortcuts](https://support.microsoft.com/en-us/office/keyboard-shortcuts-for-access-70a673e4-4f7b-4300-b8e5-3320fa6606e2) |
| Not found | No source read documents Clear Grid in the query designer (*Dummies* p. 207 has it only for Advanced Filter/Sort), undo in the designer, or the Return box's list of values. Table Names and the column properties are documented in *Inside Out*, below | |
| Join Properties' lists | Access's Join Properties shows Left Table Name, Left Column Name, Right Table Name and Right Column Name as drop-downs above the three options. Whether they change an existing join's tables and fields is not documented in any source read, and the dialog cannot be read through COM: *unverified*. Query Studio shows them as text, and makes another join with *New…* | (2026-12-13) |

### From *Inside Out* (Access 2003), chapters 7 and 8

*Inside Out* is John L. Viescas, *Microsoft Office Access 2003 Inside Out* (Microsoft Press, 2004); page numbers are the book's own. Access 2003 has menus where later versions have the ribbon, but the designer works the same way. Read on 2026-12-12.

| Behaviour | What Access does | Page |
| --- | --- | --- |
| Table row | "If you don't see this row, you can display it by choosing Table Names from the View menu." An option, Show Table Names (Tools, Options, Tables/Queries), sets it for new queries, and the book recommends it for queries on several tables | 222, 279 |
| Field drop-down | Tab to a grid column and press Alt+Down Arrow "to open the list of available fields"; Up and Down Arrow choose, Enter selects. The `*` is "next to the first entry in the Field drop-down list" | 223 |
| Selecting fields | Double-click a field list's title bar to highlight all its fields, then drag them as a group. "click on one field you want and then hold down the Ctrl key as you click on additional fields or hold down the Shift key to select a group of contiguous fields", then drag them all. Double-clicking a field puts it "into the next available slot" | 224 |
| Column properties | A query field can override Description ("displayed on the status bar" in Datasheet view), Format, Decimal Places, Input Mask, Caption ("the column heading") and Smart Tags, and Lookup properties on a Lookup tab. Opened with the Properties button with the column selected. Inherited table properties are not shown on the sheet. A caption changes the heading only, not the field's name | 224–225, 246–247 |
| Zoom | Shift+F2 opens the Zoom window; "you can click the Font button to select a larger font … Once you choose a font, Access uses it whenever you open the Zoom window again" | 233 |
| Field names | Every field needs a name; an expression gets `ExprN`. Replace it, or type `Name:` before any field, to name it | 234, 246 |
| Expression Builder | Opened with the Build button while a grid cell has focus. A text box at the top, a row of operator buttons below it, and three lists. A function is inserted with its arguments as placeholders (`<<interval>>`, `<<date1>>`) to click and overtype, or delete. Fields are pasted qualified by their table (`[tblReservations]![CheckInDate]`) so they stay unambiguous | 240–243 |
| Moving a column | Click the column selector, then drag it; to sort by a field without moving it, add it again with Show cleared | 248 |
| Show Table | Ctrl-click several tables, then Add. Show Table opens for a new query; after Close with nothing added, the View button defaults to SQL view, which shows `SELECT;` | 279, 322 |
| AutoJoin | Joins come from relationships first; with the Enable AutoJoin option on (the default), Access joins a table's primary key to a field "that has the same name and data type in the other table" | 279–280 |
| Creating joins | Drag a field onto the matching field, or choose Join Properties from the View menu and click New to pick the two tables and fields. For a join on several fields, click New again for each pair; drag and drop also makes one link at a time, "even though you can select multiple fields in either table window" | 280, 288 |
| Two relationships | When two relationships link the same tables, the designer adds both join lines, and the user deletes the one not wanted | 283 |
| Inserting columns | Insert, Column gives a blank column before the selected one. A field dropped "on top of RoomNumber in the Design grid … should place it between the EmpName field you just defined and RoomNumber" | 283 |
| Outer join arrow | After choosing option 2, "an arrow on the join line pointing from the tblEmployees field list to the tblReservations field list" | 288 |
| Totals | The Totals button adds the Total row with Group By for fields already in the grid. An aggregate is typed in the cell or chosen from its list. Sum, Avg, StDev and Var take only number or currency fields; First and Last return "an unpredictable value from within the group". Access names totals `SumOfTotalCharge` until a name is typed. Where clears Show | 296–301 |
| Totals order | "A totals query has to sort your data to be able to group it, so it returns the groups sorted left to right based on the sequence of your Group By fields" (Access's engine) | 299 |
| Crosstab | Crosstab Query on the Query menu makes a totals query with a Crosstab row: Row Heading, Column Heading, Value or Not Shown. At least one row heading, exactly one column heading, exactly one value (an aggregate). Column headings come from the data, sorted; the Column Headings property fixes which appear and in what order, and a heading left out or misspelt is silently not shown | 302–306 |
| Parameters | A name in brackets in a criteria cell; "If you want a parameter value to also display as output in the query, you can enter the parameter name in the field row of an empty column." Parameters are Text unless declared in the Query Parameters dialog. At run, Access asks "for an appropriate value for each parameter, one at a time"; a value of the wrong type shows an error "and gives you a chance to try again"; Cancel stops the query; OK with nothing typed gives Null | 308–310 |
| Query properties | Clicking the upper pane outside the field lists, then Properties, shows them: Description, Default View, Output All Fields, Top Values, Unique Values, Unique Records, Run Permissions, Source Database, Source Connect Str, Record Locks, Recordset Type, ODBC Timeout, Filter, Order By, Max Records, Orientation and the Subdatasheet properties | 310–319 |
| Top Values | "If you enter an integer value, Access displays the number of rows specified. If you enter a decimal value between 0 and 1 or an integer less than 100 followed by a percent sign (%), Access displays that percentage of rows" | 312 |
| Unique Values and Records | Unique Records returns rows whose source keys differ and only matters with several tables and output from the one side; setting Unique Values to Yes sets Unique Records to No. Neither query can be updated | 312–315 |
| Property sheet | "When a property box has a drop-down list of values, you can cycle through the values by double-clicking in the property value box" | 317 |
| SQL view only | Data-definition, pass-through and union queries are built in SQL view | 319 |
| Stored as SQL | "Access actually stores only the SQL and rebuilds the query grid each time you open a query in Design view" | 281 |

## Views and storage

- **Storage:** a saved query is its SQL text (`QueryDef.SQL`), to which Access may add spaces, semicolons and line breaks. The grid is rebuilt from it when the query reopens, and the query reopens in the view it was saved in.
- **Rewriting:** saving from Design view adds table prefixes, brackets and parentheses; OR criteria typed in one cell can come back split across columns.
- **SQL view only:** UNION, pass-through and data-definition queries, and unequal joins. Access 2003 rewrote derived tables as `[SELECT …]. AS T`.
- **Query types:** Select, Make Table, Append, Update, Delete, Crosstab; each changes the grid's rows (for example Update To replaces Sort and Show).
- **Keys:** F4 property sheet, Shift+F2 Zoom box, Ctrl+F2 Builder, F6 switches between the tables pane and the grid, Spacebar toggles Show. *Corrected 2026-12-12:* Microsoft's keyboard shortcuts page, as read that day, lists F4 and F6 but not Shift+F2 or Ctrl+F2. Shift+F2 is confirmed by *Dummies* p. 258 and *Inside Out* p. 233; Ctrl+F2 is *unverified*.

Sources: [QueryDef.SQL](https://learn.microsoft.com/en-us/office/client-developer/access/desktop-database-reference/querydef-sql-property-dao), [SQL-specific queries](https://learn.microsoft.com/en-us/office/vba/access/concepts/miscellaneous/sql-specific-query), [Introduction to queries](https://support.microsoft.com/en-us/access/introduction-to-queries), [Keyboard shortcuts](https://support.microsoft.com/en-us/office/keyboard-shortcuts-for-access-70a673e4-4f7b-4300-b8e5-3320fa6606e2), [Q&A: Access modifying queries](https://learn.microsoft.com/en-ca/answers/questions/5193823/ms-access-2019-automatically-modifying-queries).

## The screen and the query window

Read from the books' screenshots on 2026-12-13: *Dummies* figures 13-1, 13-3, 13-11, 13-12, 13-14 and 15-1 (pp. 214–244), and *Inside Out* pp. 27–28. The figures are Access 2019; the Add Tables pane is Access for Microsoft 365's.

| Part | What Access shows | Source |
| --- | --- | --- |
| The workspace | A title bar (Quick Access Toolbar with Save and Undo at the left, the database's name in the middle); the ribbon below it; the Navigation Pane down the left side; open objects "in the main, central part of the window"; a status bar along the bottom | *Dummies* pp. 19–20, figures 13-1 and 13-14 |
| The ribbon | While a query is in Design view, the *Query Tools Design* tab (*Query Design* in Microsoft 365) is chosen. Its groups, left to right: **Results** (View, Run); **Query Type** (Select, Make Table, Append, Update, Crosstab, Delete, Union, Pass-Through, Data Definition); **Query Setup** (Show Table, or Add Tables; Insert Rows, Delete Rows, Builder, Insert Columns, Delete Columns, Return); **Show/Hide** (Totals, Parameters, Property Sheet, Table Names). The current query type and the Totals and Table Names toggles show as pressed. Unique Values is not on the ribbon: it is a property | *Dummies* figures 13-14 and 15-1 |
| Navigation Pane | Headed *All Access Objects*, with a search box, then groups (*Tables*, *Queries*) that fold up at their header; plain rows of icon and name. The « button shuts it to a narrow bar labelled *Navigation Pane* (figure 15-1). Double-clicking an object opens it; tables are dragged from it into a query's upper pane | *Dummies* pp. 19–20, figures 13-14, 15-1 |
| Query window | One window (a document tab) titled with the query's name: *Query1* until it is saved. It fills the central area; nothing scrolls the page | *Dummies* figures 13-11, 13-14 |
| Two panes | "In the upper part of a Query window in Design view, you can see the field lists … In the lower part … the design grid", with a horizontal scroll bar; F6 moves between them. A split bar between the panes resizes them. Neither pane has a heading or a caption | *Inside Out* pp. 27–28, *Dummies* figure 13-12 |
| Upper pane | A plain light-grey area, scrolling both ways. A field list is a small white box: its title bar holds the source's name, centred; then `*`, a key icon beside primary-key fields, and field names only, without types; a scroll bar when the box is too short. There is no close button: the title bar is selected and Delete removes it. Join lines are thin lines from field to field, with a short horizontal stub at each end, and *1* and *∞* where the relationship enforces referential integrity; no text label | *Dummies* figures 13-11, 13-12, 15-1 |
| Lower pane, the grid | Row labels down the left, right-aligned and ending in a colon: *Field:*, *Table:*, *Total:*, *Sort:*, *Show:*, *Criteria:*, *or:*, with no label above them. Above each column, a thin grey selector bar, blank. Cells are blank until filled: no hints; Sort is blank, not *Not sorted*. A drop-down arrow appears only in the current cell. The Show box is centred. The grid always shows empty columns to its right edge and empty rows below *or:*; there is no *Add field* button. There is no Alias row: the output name is typed as `Name: expression` in the Field cell | *Dummies* figures 13-1, 13-3, 13-12, 13-14, 15-1 |
| Views | Design view, SQL view and Datasheet view replace one another in the same window. The View button (Results group) switches, its arrow lists the views; the status bar's view buttons at its right end (Datasheet, SQL, Design) do the same; Run shows Datasheet view. "Click the View button on the toolbar to run the query and see the query results in Datasheet view" | *Inside Out* p. 28, *Dummies* p. 144 and figure 13-14 |
| Status bar | *Ready* at the left, where a query field's Description also shows in Datasheet view; at the right, key indicators such as *Num Lock* and the view buttons | *Dummies* figures 13-1, 13-14, 15-1; *Inside Out* pp. 224–225 |
| Property Sheet | A pane docked at the right of the window, headed *Property Sheet*, then *Selection type: Query Properties* (or *Field Properties*, *Field List Properties*), tabs (*General*, …) and a two-column list of property names and values | *Dummies* p. 340 (pictured with a report) and p. 366 ("The Property Sheet window opens to the right of the query grid") |
| Ribbon tabs | With a database open: *File*, *Home*, *Create*, *External Data*, *Database Tools*, and a context tab for the open object (*Query Design*). Home's groups: Views, Clipboard, Sort & Filter, Records, Find, Window, Text Formatting. Create's: Templates, Tables, Queries (Query Wizard, Query Design), Forms, Reports, Macros & Code. "Many of their buttons are dimmed … until you're doing something that warrants their use" | *Dummies* pp. 29–31, figures 2-5 and 2-7 |
| File tab | Backstage view, a full-page screen over the workspace: a Back arrow, then Info, New, Open, Save, Save As, Print, Close, Account, Feedback and Options down the left. It opens on Info, "showing information about the open database"; the Quick Access Toolbar disappears until Back | *Dummies* pp. 31–32, figure 2-10 |
| View button | A split button: "click the View button from the Home tab of the Ribbon. This toggles between Design and Datasheet views"; the bottom half or its triangle opens a menu of the views | *Dummies* pp. 31, 110, figures 2-9 and 7-1 |
| Opening an object | "Open and view its various parts just by double-clicking them in that leftmost panel; whatever you open appears in the main, central part of the window" | *Dummies* pp. 19–20 |
| Property Sheet tabs | A query field's properties are on a *General* tab and its Lookup properties on a *Lookup* tab (*Inside Out* pp. 224–225); a form control's sheet has Format, Data, Event, Other and All | *Inside Out*, *Dummies* figure 2-11 |
| Design grid rows | Several empty rows show below *or:*, unlabelled; criteria typed into any of them are further alternatives | *Dummies* figures 13-1, 13-3, 15-1 |
| Add Tables | In Microsoft 365 a task pane, not a dialog: it "stays open while you work and replaces the modal Show Tables dialog box". Tabs *Tables*, *Links*, *Queries*, *All*; a search box; items are dragged into the upper pane, or chosen (Shift and Ctrl to select several) and added with *Add Selected Tables*. Access 2019's Show Table is a dialog with tabs *Tables*, *Queries*, *Both* and buttons *Add* and *Close* (figure 13-11) | [The Add Tables task pane](https://support.microsoft.com/en-us/office/the-add-tables-task-pane-56eb7df2-8a52-4e90-a7e0-8f891a5c56bd), *Dummies* figure 13-11 |

## Shortcut menus, read from Access

Read on 2026-12-13 from Access for Microsoft 365's command bars through its object model, with Access hidden, as on 2026-12-12; then every menu Query Studio has a counterpart for. Items Access hides in a context (Reconvert, Hangul Hanja Conversion, source control, the ADP query types) are left out. `|` marks a separator; `▸` a submenu; `[ ]` the shortcut key Access shows.

| Menu (command bar) | Items, in Access's order |
| --- | --- |
| Upper pane (`Query`) | SQL View, Datasheet View \| Show Table…, Parameters… \| Query Type ▸ (Select Query, Crosstab Query, Make Table Query…, Update Query, Append Query…, Delete Query), SQL Specific ▸ (Union, Pass-Through, Data Definition) \| Relationships… \| Properties… \| Close |
| Join line (`Query Design Join`) | Join Properties, Delete [Del] |
| Field list (`Query DesignFieldList`) | Open, Design View, Size to Fit, Remove Table \| Properties…. There is no separate menu for a field in a field list: the field list's is the only one |
| Grid (`Query DesignGrid`) | Totals, Table Names \| Cut, Copy, Paste \| Build…, Zoom… \| Properties… |
| Property Sheet (`Query Design Properties`) | Build…, Zoom… \| Cut, Copy, Paste |
| SQL view's text (`Query SQLText`) | Cut, Copy, Paste |
| SQL view's title bar (`Query SQLTitleBar`) | Query Design, Datasheet View \| Properties… |
| Datasheet (`Query Design Datasheet`) | Query Design, SQL View \| Cut, Copy, Paste \| Font…, Datasheet…, Unhide Fields \| Close |
| Datasheet cell (`Query Design Datasheet Cell`) | Cut, Copy, Paste \| Sort Ascending, Sort Descending \| filters by the cell's value (Equals, Does Not Equal, Contains, …) |
| Datasheet column heading (`Query Design Datasheet Column`) | Sort Ascending, Sort Descending \| Copy, Paste \| Field Width, Hide Fields, Unhide Fields, Freeze Fields, Unfreeze All Fields |
| Datasheet row selector (`Query Design Datasheet Row`) | New Record [Ctrl++], Delete Record \| Cut, Copy, Paste \| Row Height… |
| Navigation Pane, a table (`Navigation Pane object Pop-up`) | Open, Design View \| Export ▸ (Excel, Text File, …) \| Rename, Hide in this Group, Delete \| Cut, Copy, Paste [Ctrl+V] \| Object Properties |
| Navigation Pane, a query (`Navigation Pane query or macro Pop-up`) | Open, Design View, SQL View \| Export ▸ \| Rename, Hide in this Group, Delete \| Cut, Copy, Paste [Ctrl+V] \| Object Properties |
| Navigation Pane, a group's header (`Navigation Pane Group Header Pop-up`) | Sort By ▸ (Sort Ascending, Sort Descending \| Name, Type, Created Date, Modified Date, Remove Automatic Sorts), View By ▸ (Details, Icon, List), Show all groups \| Rename, Delete \| Expand Group, Collapse Group, Expand All, Collapse All \| Show Only This Group, Hide, Unhide \| Paste [Ctrl+V] |
| Navigation Pane, its empty part (`Navigation Pane Pop-up`) | Category ▸, Sort By ▸, View By ▸, Show all groups \| Paste [Ctrl+V] \| Search Bar |
| An object's document tab (an unnamed command bar) | Save, Close \| Close All \| the object's views: Form View, Report View, Layout View, Design View, SQL View, Datasheet View, Print Preview, those that apply. Microsoft's help agrees: "right-click the tab to save the object or switch views … right-click on a tab and select Close All" ([Show or hide object tabs](https://support.microsoft.com/en-us/access/show-or-hide-object-tabs)) |
| Totals and Table Names on the grid's menu | Shown pressed when on: read from a query open in Design view, their State is down (-1) in a totals query and with table names shown, up (0) otherwise |
