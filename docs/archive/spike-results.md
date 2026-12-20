# Phase 1 spike results

> **Archived on 20 December 2026.** See the [technical design](../technical-design.md) for current decisions.

2026-11-28 · Companion to the [technical design](../technical-design.md). Stack: Calcite 1.42.0, sqlite-jdbc 3.54.1.0, Java 27 (the project has since moved to Java 25). Spike 2 and the Top Values ties work were later dropped with Access SQL support.

All four spikes answered their question with **yes**. 43 spike tests passed against the Northstar sample database. Each compiled query was checked by running it on SQLite and comparing the rows with hand-written SQL. The design holds; the changes it needs are listed per spike and applied to the technical design.

| Spike | Question | Answer |
| --- | --- | --- |
| 1. Bind parameters | Can literals become `?` parameters after `SqlToRel`, with `SEARCH` expanded? | Yes, for IN, NOT IN, BETWEEN, NOT BETWEEN, LIKE, HAVING, booleans and dates; identical rows in all 8 cases |
| 2. Access criteria | Can Calcite's parser read Access criteria with a small pre-pass? | Yes, all 19 Access cell forms tried, and the result validates and runs. The pre-pass does more than planned |
| 3. Join tree | Can Access's ambiguous-outer-join rule be implemented exactly, with order-independent SQL? | Yes: Access's two ambiguous examples are refused, its three valid ones run correctly, and canvas order does not change the SQL |
| 4. SQLite semantics | Dates, case-insensitive text, Top Values with ties? | Yes, with three dialect adjustments |

## Spike 1: bind parameters after `SqlToRel`

- A `RexShuttle` applied to every node (through `RelHomogeneousShuttle`) replaces each literal (except NULL, `SYMBOL` and `SARG`) with a `RexDynamicParam` of the literal's type. It expands any `SEARCH` with `RexUtil.expandSearch` first.
- **Correction from the learning tests:** through the `Planner`, `SqlToRel` never produces `SEARCH`: IN lists arrive as `OR` of equalities and BETWEEN as `AND` of two comparisons. `SEARCH` only appears when `RelBuilder` simplification is used, so expanding it is a safeguard, not a required step.
- **Long IN lists:** with 20 or more values, `SqlToRel` turns IN into a join against `VALUES` by default. Setting `SqlToRelConverter.config().withInSubQueryThreshold(Integer.MAX_VALUE)` keeps it as a condition.
- `RelToSqlConverter` writes the parameters as `?`, and `SqlString.getDynamicParameters()` gives their textual order, which orders the bind values. HAVING parameters come after WHERE ones, as expected.
- Expanded forms appear in the target SQL: `IN (a, b)` becomes `x = ? OR x = ?`, and `BETWEEN` becomes `x >= ? AND x <= ?`. The canonical SQL view keeps the user's IN and BETWEEN; only the target SQL shows the expansion.
- Bind values come from the literal: `NlsString` as text, exact numerics as long or double (never `BigDecimal`, which the SQLite driver binds as TEXT), dates as ISO text.

## Spike 2: Access criteria through Calcite's parser

**Finding that changes the design:** Calcite cannot parse Access's `"double-quoted text"` together with `[bracketed]` identifiers. `CharLiteralStyle.BQ_DOUBLE` only takes effect in Calcite's BigQuery (backtick) lexical state, not with `Quoting.BRACKET`. So the pre-pass converts Access strings to SQL strings (`"O'Brien"` → `'O''Brien'`) before parsing.

The pre-pass, now fully specified, does only what Calcite has no syntax for:

| Access form | Becomes | Why |
| --- | --- | --- |
| `"text"` | `'text'` | See above |
| `#2026-11-01#`, `#11/15/2026#` | `DATE '2026-11-01'` | No Access date literal in Calcite |
| `&` | `\|\|` | Access concatenation |
| `Yes`, `No` | `TRUE`, `FALSE` | Access constants |
| `Date()`, `Len(…)` and other Access functions | `CURRENT_DATE`, `CHAR_LENGTH(…)` | Function mapping (to become an Access operator table) |
| A segment starting with an operator (`>= 100`, `Like …`, `In(…)`, `Between … And …`, `Is Null`) | Implied operand inserted | Done per top-level And/Or segment, so `> 100 And < 300` gives the column twice, as Access does; Between's own And is skipped |
| `Not value` | `<> value` | Access shorthand |
| A segment that is a bare value (`248`, `"O'Brien" Or "Smith"`) | `column = value` per segment | Access applies equality to each alternative |

After parsing, a `SqlShuttle` replaces the implied-operand placeholder with the column, and turns **unbracketed** bare words into text. That is Access's rule: `Completed` means `"Completed"`. `SqlIdentifier.isComponentQuoted` tells bracketed from bare, and names Calcite resolves as functions (`CURRENT_DATE`) are left alone. Parse errors carry line and column positions for underlining the cell.

## Spike 3: join graph to join tree

- **Rule, as Access states it:** an outer join may not point at a table that takes part in an inner join, and two outer joins may not point at the same table. Violations get Access's exact message.
- **Algorithm:**
  1. The tables no arrow points at form the core. They are joined by their inner lines, with every inner line to already-placed tables as one compound ON clause, so inner cycles work.
  2. Unconnected core parts are `CROSS JOIN`ed.
  3. Outer joins are then attached outward from placed tables, which supports chains such as `A --> B --> C`.
- Sorting the core and the attachment order by name makes the SQL independent of canvas order.
- The generated FROM clause is canonical Calcite SQL; `RelToSqlConverter` keeps it as written for SQLite.

## Spike 4: SQLite semantics

- **Dates:** typing SQLite date columns as Calcite `DATE` is the better choice. It gives full validation and date functions. Two adjustments make it work: the SQLite dialect writes date literals as plain ISO text (`'2026-11-01'`), because SQLite rejects `DATE '…'`, and dates are bound as ISO strings. Typing dates as `VARCHAR` also runs, but loses date validation. This reverses the earlier plan of mapping SQLite dates to character types.
- **Case-insensitive text, as Access:** after `SqlToRel`, a `RexShuttle` on Filter conditions wraps both sides of text comparisons and LIKE in `LOWER()`, after expanding `SEARCH`. It returns the same rows as a correctly-cased query. It is portable, at the cost of index use on those columns.
- **Top Values with ties:** Calcite does not parse `FETCH … WITH TIES`. The equivalent is built on the relational form with `RelBuilder`: `RANK() OVER (sort order)` filtered against `n`, or against `CEIL(n/100 × COUNT(*) OVER ())` for percentages. For "top 3 countries by orders" it returns five rows (USA, UK and the three countries tied on 2), as Access does. It needs window functions, which SQLite has had since 3.25.
- **NULL ordering:** `Frameworks.getPlanner` takes NULL ordering from `CalciteConnectionConfig.defaultNullCollation`, not from the validator config. Setting it to the dialect's collation (SQLite: LOW) stops Calcite writing `NULLS FIRST` that the user never asked for.

## What happens to the spike code

The code that would become production code is deleted, because it was not written test-first: the parameter replacer, the criteria pre-pass, the join-tree builder, the case-insensitivity shuttle and the Top Values builder. It is rebuilt test-first in phase 2, and the spike cases above become its first tests.

The tests that only check how Calcite, SQLite and the driver behave are kept as permanent **learning tests** in `learning-tests/`: 27 tests, all passing. They will catch a library upgrade that changes behaviour this design relies on:

| Test class | What it pins |
| --- | --- |
| `CalciteSqlGenerationLearningTest` (11) | IN and BETWEEN arrive without `SEARCH`; long IN lists become `VALUES` joins unless the threshold is raised; `expandSearch` works; `?` markers and their order; ordinal ORDER BY and its conformance fix; ANSI date literals and the unparse fix; RIGHT JOIN rewritten as LEFT; NULL ordering from the connection config; platform line separators; no `WITH TIES`; `RANK() OVER` runs on SQLite |
| `CalciteParserLearningTest` (10) | `[brackets]` quote identifiers; `"text"` does not parse with bracket quoting; bare words are unquoted identifiers; `CURRENT_DATE` parses as an identifier; `Date()` and `#date#` do not parse; operators parse once the column is in place; parse errors carry positions |
| `SqliteDriverLearningTest` (6) | `BigDecimal` is bound as TEXT and breaks aggregate comparisons; SQLite rejects `DATE '…'` and compares ISO text dates; `=` is case-sensitive while LIKE is not for ASCII; the bundled SQLite has window functions and RIGHT JOIN; read-only connections refuse writes |

## Phase 6 spikes (2026-12-12)

Phase 6 (Access designer fidelity) began with five spikes, one for each open question in the technical design's *Decisions needed and risks*. Each ran with Calcite's stock dialects against the Northstar sample on SQLite and PostgreSQL. Each compared the rows with a query written by hand or worked out by hand. The 21 tests are kept as learning tests; no spike code went into production.

| Spike | Question | Answer |
| --- | --- | --- |
| Top Values % (G30) | Can "the first *n*% of rows in sort order" be canonical SQL that Calcite writes for both databases? | Yes. `QUALIFY` parses in Calcite's standard parser, and Calcite writes it as a subquery that both databases run |
| Crosstab (G35) | Does one conditional aggregate per heading survive Calcite and give a crosstab's cells? | Yes, kept as `SUM(CASE …)` and equal to a pivoted totals query on both databases |
| Unique Records (G36) | Is there a standard form of `DISTINCTROW`? | Yes: the other sources in a correlated `EXISTS`, which Calcite keeps as written |
| A parameter alone in a Field cell (R14) | Can Calcite type it? | Not alone, but a `CAST` gives it a type. The spike also found that the SQLite dialect writes casts that SQLite rejects |
| Expression Builder's functions (G27) | Which standard functions run on each database? | All 24 candidates on PostgreSQL. On SQLite, four fail: CAST, COALESCE, EXTRACT and OVERLAY |

**Top Values %.** `SELECT … QUALIFY (ROW_NUMBER() OVER (sort) - 1) * 100 < COUNT(*) OVER () * p ORDER BY sort` returns the first ceil(rows × p / 100) rows. The integer comparison gives the ceiling without `CEIL`, which SQLite has only when built with its math functions.

- Calcite has no `FETCH … PERCENT`, and its parser refuses one.
- For dialects without `QUALIFY`, `RelToSqlConverter` writes a subquery with a boolean `"QualifyExpression"` column and filters on it. It does this for a totals query too.
- Of the 20 orders, 25% returns 5 rows, 12% returns 3 (2.4 rounded up), 1% returns 1 and 100% returns all 20.

**Crosstab.** `SELECT row headings, AGG(CASE WHEN heading = 'v' THEN value END) AS "v", … GROUP BY row headings`:

- Calcite keeps the `CASE`. With no planner rules it does not turn it into `FILTER`.
- Calcite's standard parser refuses Access's `TRANSFORM … PIVOT`.
- A heading that is not a name, such as `1`, is a quoted column name.
- The headings themselves are one `SELECT DISTINCT … ORDER BY` away.
- An empty cell is NULL for Sum, as in Access, but 0 for Count, where Access leaves the cell blank.

**Unique Records.** `SELECT shown fields FROM source WHERE EXISTS (SELECT * FROM the other sources WHERE their joins to source AND their criteria)`:

- Calcite writes the correlated `EXISTS` as written, with no join and no aggregate.
- It returns each matching row of the source once, where the join repeats it.
- Two source rows with the same shown values stay two rows, unlike `SELECT DISTINCT`, which is what tells Unique Records from Unique Values.

**Parameter typing.** On types:

- Calcite refuses `SELECT ?` ("Illegal use of dynamic parameter"); `CAST(? AS VARCHAR)` or a declared type validates.
- PostgreSQL itself runs an untyped select-list parameter as text, so only Calcite needs the cast.
- **Finding:** the stock SQLite dialect writes `CAST(x AS VARCHAR CHARACTER SET "ISO-8859-1")`, which SQLite cannot parse; SQLite takes `CAST(x AS TEXT)`.

**Functions.** 24 candidates were tried, in four groups: text, numbers, dates and times, and conversion and conditions. Each was compiled by Calcite with the stock dialect and run.

- On PostgreSQL every one runs.
- On SQLite, CAST and COALESCE fail with the character-set cast above; Calcite rewrites COALESCE on text into a `CASE` with that cast. EXTRACT and OVERLAY fail because SQLite has no syntax for them.
- Query Studio's SQLite dialect corrects none of these, so a Field or criteria cell using COALESCE on text, CAST to VARCHAR, or EXTRACT fails today on SQLite when the query runs. This was a bug in built code. It was fixed test-first before phase 6's features (2026-12-12): the shared suite's `functions-in-cells` case reproduced it, and the SQLite dialect now writes text casts as `TEXT` and EXTRACT with `strftime`. The learning test still pins the stock dialect.

| Test class | What it pins |
| --- | --- |
| `CalciteTopPercentLearningTest` (5) | No `FETCH … PERCENT`; `QUALIFY` parses and is written as a subquery; the ceiling share on SQLite and PostgreSQL; over a totals query |
| `CalciteCrosstabLearningTest` (6) | No `TRANSFORM … PIVOT`; conditional aggregates kept as `CASE`; cells equal a pivoted totals query on both databases; headings from one distinct query; numeric headings quoted; Count 0 and Sum NULL for an empty cell |
| `CalciteUniqueRecordsLearningTest` (4) | The correlated `EXISTS` gives each source row once on both databases, is written as written, and keeps source rows whose shown values are equal |
| `CalciteParameterTypingLearningTest` (4) | A lone parameter is refused; a CAST types it; the stock SQLite dialect writes a character set SQLite rejects; PostgreSQL runs an untyped one as text |
| `CalciteFunctionsLearningTest` (2) | Which of the 24 candidate functions fail on each database with the stock dialects |
