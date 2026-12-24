# Query Studio technical design

**Version 1.0 · Architecture and implementation reference · Updated 23 December 2026**

The [implementation plan](IMPLEMENTATION_PLAN.md) governs the migration to Java use cases and the shared React stack. Native JavaScript descriptions and dated delivery phases below describe the existing build. See the [project file guide](USER_GUIDE.md#what-gets-saved) for persistence and recovery.

**Contents**

- [Summary](#summary) · [Requirements](#requirements) · [Architecture overview](#architecture-overview) · [Catalog](#catalog)
- [Canonical query representation](#canonical-query-representation) · [Designer to SQL mapping](#designer-to-sql-mapping) · [Criteria and expressions](#criteria-and-expressions) · [Compilation pipeline](#compilation-pipeline)
- [Execution](#execution) · [Security model](#security-model) · [Saved queries and schema drift](#saved-queries-and-schema-drift) · [Workspaces and open queries](#workspaces-and-open-queries) · [Java use cases and HTTP boundary](#java-use-cases-and-http-boundary) · [Opening and switching databases](#opening-and-switching-databases)
- [Automated demo isolation](#automated-demo-isolation) · [API contract sketch](#api-contract-sketch) · [Database dialects](#database-dialects) · [Testing strategy](#testing-strategy)
- [Decisions needed and risks](#decisions-needed-and-risks) · [Delivery plan](#delivery-plan)

## Summary

Query Studio is an Access-style visual query designer backed by Java middleware in which Apache Calcite is the semantic core: Calcite's schema, type system, parser, validator and relational algebra represent every query, and the target database's SQL is generated from them. The browser edits a design; the server owns the catalog, the canonical query, validation, SQL generation and execution.

**A designer, not a query tool (2026-11-28).** Query Studio is one component of a larger system. Its output is a valid SQL string for the target database; how that string reaches the systems that run queries is outside this design. Running a query here only validates and previews the design, so execution stays small: a bounded, read-only preview.

**Delivery is strict test-driven development.** No production code is written except to make a failing test pass. The delivery plan sets out the rules.

**Goals**

- Connect to a database, read its catalog, and load tables, columns, keys and foreign keys into the designer.
- Let users build SELECT queries with the canvas-and-grid interaction defined by the prototype, with a SQL view that stays in step with the design in both directions.
- Generate correct, parameterised SQL for each supported database from one canonical representation. SQLite first.
- Be safe to point at production databases: read-only, validated, bounded and audited.

**Non-goals for the first release**

- Data modification (INSERT, UPDATE, DELETE, make-table, append) and DDL.
- Calcite executing queries itself (no federation, no enumerable execution). Calcite generates SQL; the target database runs it.
- A visual designer for every possible SQL query. Queries the designer cannot represent open in SQL view only, as Access does.

**Inputs to this design**

- The prototype `query-studio.html` defines the UI concept and layout only. Its code, data structures, criteria grammar and join rules are not requirements. A separate [UI concept specification](FUNCTIONAL_DESIGN.md) captures what users see and do.
- A first implementation attempt was discarded. It built its own catalog model, type enums, criteria parser and validator, and used Calcite only to print SQL. This design replaces that approach; the lessons it produced are recorded in the dialect section.

## Requirements

The [functional requirements](FUNCTIONAL_DESIGN.md#product-requirements) and [designer checklist](FUNCTIONAL_DESIGN.md#behaviour-checklist) define the expected results.

## Architecture overview

Every query exists in exactly one canonical form, a Calcite `SqlNode` tree, and every other form is derived from it: the design view the browser shows, the target SQL the database runs, and the text that is saved. The middleware is a Quarkus service; Calcite is a library inside it, never a separate engine.

```mermaid
flowchart LR
    ui["Browser · qs-ui"] -->|HTTP| api["qs-api · REST and sign-in"]
    api --> server["qs-server · permissions and workflows"]
    server --> store[("Saved queries and audit")]
    server --> engine["qs-engine · Calcite and JDBC"]
    engine -->|read only| target[("Target database")]
```

The browser calls `qs-api`. The API delegates to `qs-server`, which uses `qs-engine` to compile queries and execute them over JDBC.

**Request flow for a design change**

1. The browser sends the edited design view and layout.
2. The design mapper builds the canonical `SqlSelect` from it.
3. The compiler parameterises literals, validates against the connection's Calcite schema, converts to relational algebra and writes target SQL with the connection's `SqlDialect`.
4. The server returns the canonical SQL, the target SQL, the result row type and any diagnostics mapped back to design elements.

**Request flow for an edited SQL view** runs the other way: the server parses and validates the SQL, then the design mapper rebuilds a design view if the query is representable.

**Modules (Maven)**

The parent POM assembles four production modules and one test-support module.

| Module | Responsibility |
| --- | --- |
| `qs-engine` | Maps designs, reads metadata, compiles SQL and runs read-only queries |
| `qs-server` | Applies permissions, coordinates the engine, stores versions and records audit events |
| `qs-api` | Hosts the REST API, authentication and Quarkus runtime |
| `qs-ui` | Packages the static browser application |
| `qs-testkit` | Provides shared database fixtures to tests and runs Calcite and JDBC learning tests |

**Engine packages**

The five packages under `dev.mars.querystudio.engine` share one JAR. [EngineArchitectureTest](../qs-engine/src/test/java/dev/mars/querystudio/engine/EngineArchitectureTest.java) checks the compiled dependencies with `jdeps`. Catalog and compiler can use dialects. Design and execution can use the compiler and dialects. Dialects has no dependencies on other engine packages.

| Package | Responsibility | Main Calcite types |
| --- | --- | --- |
| `catalog` | Builds a Calcite schema per connection, loading each table's columns, keys and foreign keys on first use | `AbstractSchema`, `AbstractTable`, `Statistic`, `RelReferentialConstraint`, `RelDataType` |
| `design` | Maps the design view to the canonical `SqlSelect` and back | `SqlSelect`, `SqlJoin`, `SqlIdentifier`, `SqlCall` |
| `compiler` | Parameterisation, validation, `SqlToRel`, `RelToSql`, diagnostics | `Planner`, `SqlValidator`, `RelRoot`, `RelToSqlConverter`, `SqlDialect` |
| `dialects` | Per-database extensions: dialect, type and binding rules, catalog quirks | `SqlDialect` subclasses, `RelDataTypeSystem` |
| `execution` | JDBC execution with typed binding, limits, cancellation, result typing | none beyond `RelDataType` |

The API serves both HTML pages and shared native modules from the `qs-ui` dependency.

## Catalog

Each connection's catalog is a Calcite `Schema`: tables carry `RelDataType` row types and a `Statistic` holding primary keys and foreign keys, so the validator, the design mapper and the UI all read one model.

**Implementation: our own `Schema`, not `JdbcSchema` as-is.** `JdbcSchema` reads tables and columns from JDBC metadata, but in Calcite 1.42 it falls short in two ways we checked:

- `JdbcTable` does not override `getStatistic()`, so keys and foreign keys are reported as unknown.
- Its JDBC-to-Calcite type mapping (`sqlType`) is private, so per-database corrections cannot be applied.

So `engine.catalog` implements Calcite's schema SPI directly: `CatalogReader` builds a root schema, with an `AbstractSchema` for each database schema, holding one `CatalogTable extends AbstractTable` per table or view. It is built from `DatabaseMetaData` (`getTables`, `getColumns`, `getPrimaryKeys`, `getImportedKeys`), following `JdbcSchema`'s conventions. Tables implement neither `ScannableTable` nor `TranslatableTable`: Calcite plans against them but cannot execute against them.

| Catalog fact | Calcite representation |
| --- | --- |
| Schema, table, view | Nested `SchemaPlus` entries; `Schema.TableType.TABLE` or `VIEW` |
| Column and type | `RelDataTypeField` with `RelDataType`: `SqlTypeName`, precision, scale, nullability |
| Primary key, unique keys | `Statistic.getKeys()` as `ImmutableBitSet`s |
| Foreign key, including compound | `Statistic.getReferentialConstraints()` as `RelReferentialConstraint` |
| UI display category (number, text, date…) | Derived in the page from the column's `SqlTypeName` (its type badge); never stored |

**Type mapping is a dialect concern.** JDBC drivers report types inconsistently, so each dialect supplies a `ColumnTypeResolver` that turns (JDBC type code, declared type name, size, scale) into a `RelDataType`. For SQLite it applies the affinity rules and recognises conventional names for booleans, dates and timestamps, which SQLite stores as integers or ISO-8601 text.

**Identifiers keep the database's exact names.** The parser is configured case-sensitive with unquoted casing unchanged (`Lex.JAVA` style), so `Orders` and `orders` stay distinct and nothing is silently upper-cased.

**Caching and refresh (planned 2026-11-28; superseded by the notes below).** The plan was to build the schema once per connection and cache it, rebuilding it on an explicit refresh, on an interval, or when validation reports an object the cache does not know, with large catalogs loading columns on first use through `AbstractSchema.getTableMap()`. What was built instead, and why, follows.

*As built (2026-12-05):* the catalog loads lazily and is not cached. `CatalogReader.read(ConnectionSource, dialect)` reads the table names; each `CatalogTable` reads its columns, primary key and foreign keys the first time Calcite asks for its row type or statistic, on a connection opened for that read, and a foreign key is resolved against the table it references only then. Every request builds such a schema (`Catalogs.schema`), so it reads only the tables its query names. The table list (`GET …/catalog`) reads the same way and returns names, qualified names and kinds only, so it costs one metadata query; a table's fields, key and nullability come from `design:add-source` when it is added (2026-12-06; before, the list read every table's details, a median of 1,313 ms on 1,000 tables, now 12 ms). Rather than `Lookup<Table>`, as first planned, the schema holds one table object per name and each object loads itself: the names are one metadata query, and nothing else changes for Calcite.

*Measured (2026-12-05):* `design:compile` answers with a `Server-Timing` header (`catalog;dur=…, compile;dur=…`), and `ResponsivenessTest` checks N5 with the median of 21 requests after warming up, on Northstar and on a generated catalog of 1,000 tables (`LargeCatalog`: 12 columns and a foreign key a table). Reading a whole catalog takes about 1 ms a table on SQLite, so read eagerly the large catalog's median was 1,081 ms; read lazily it is 43 ms (Northstar about 25 ms). Decided: no catalog cache, since N5 holds without one; it is reconsidered only if a measurement on a real database says otherwise.

*Measured (2026-12-23, A11):* `ResponsivenessTest` also times a grid edit that the server stores and then compiles: a median of about 30 ms on SQLite, PostgreSQL and the 1,000-table catalog. `EditSpeedTest` times the same edit in Chromium on SQLite, from leaving the cell to the new SQL. The page used to wait 120 ms before it compiled, to group fast changes. Edits now go to the server one at a time, so it compiles as soon as the server has one. That took the median from 155 ms to 22 ms.

**Schemas (decided 2026-12-05).** A database with schemas gets one Calcite sub-schema per schema, and every table is named by schema and table: saved SQL says `"public"."Orders"`, never `"Orders"`, so a name means the same table whatever the connection's default schema, and two schemas may each have an `Orders`. A database without schemas (SQLite) reports none, and its tables stay in the root, named alone. A table's identity is its qualified name everywhere: `CatalogTable.qualifiedName()`, foreign keys (`RelReferentialConstraint` names), the catalog API (`qualifiedName`, `referencedTable`), `design:add-source` (`table` is a qualified name) and the page. The cost: the same design saved on SQLite and on PostgreSQL gives different SQL.

**Visibility.** System schemas and tables are hidden per dialect (for example `sqlite_*`; PostgreSQL's `pg_*` schemas and `information_schema`). Per-connection permissions can hide further schemas, tables or columns; hidden objects are absent from the Calcite schema, so the validator rejects any query that names them.

## Canonical query representation

A query is a Calcite `SqlSelect` tree, saved as SQL text in Calcite's own dialect (`CalciteSqlDialect`), with the canvas layout saved beside it. This is the Access model: Access stores SQL and rebuilds Design View from it.

**What is saved**

| Part | Form | Example |
| --- | --- | --- |
| Query | Calcite-dialect SQL, validated against the connection at save time | `SELECT c."name" FROM "Customers" AS c …` |
| Layout | JSON keyed by FROM-item alias | `{"c": {"x": 48, "y": 48}}` |
| Metadata | Owner, connection, name, version, timestamps, catalog fingerprint | Used for sharing and drift checks |

The text is Calcite SQL, not any database's dialect: it compiles for whichever database the connection uses. Its table names are the database's own, though, schema included where the database has schemas (see *Catalog*), so a saved query moves only between connections whose tables have the same qualified names: SQL saved on PostgreSQL names `"public"."Orders"` and does not open on SQLite. Calcite SQL is a stable, readable, diffable serialisation of `SqlNode`; Calcite has no stable JSON form for it.

**The design view is a projection, not a second model.** The browser needs data shaped like the canvas and grid. The server derives that design view from the `SqlSelect` and turns an edited design view back into one. The design view is an API document, versioned with the API and never compiled directly. A saved query stores canonical SQL and layout, never the design view. An open editor does store its design view, as unsaved work that expires (see [Workspaces and open queries](#workspaces-and-open-queries)). Its vocabulary is Calcite's: join types are `org.apache.calcite.sql.JoinType` names, aggregates are `SqlKind` names, types are `SqlTypeName`s, and criteria are expression text parsed by Calcite. There are no parallel Java enums.

**Alternatives considered**

| Option | Verdict | Reason |
| --- | --- | --- |
| Custom JSON query model (the discarded first attempt) | Rejected | Re-implements Calcite badly; encodes UI limits (two OR rows, tables by name only) into the contract |
| `RelNode` serialised with `RelJsonWriter` | Rejected | Plan-level: loses aliases, select-list order and criteria grouping; tied to Calcite internals between versions |
| Target-dialect SQL | Rejected | Ties saved queries to one database; can't re-target or validate dialect-neutrally |
| Calcite SQL + separate layout | **Chosen** | One canonical tree, validator-backed, two-way SQL view, portable across dialects |

## Designer to SQL mapping

The design mapper (`engine.design`) is the one place that knows both the UI concept and Calcite's SQL tree. Every design element maps to a specific part of a `SqlSelect`, the mapping runs in both directions, and each rule copies the Access query designer as recorded in the [Access reference](archive/2026-12-21/access-reference.md).

| Design element | `SqlSelect` part | Rule, as in Access |
| --- | --- | --- |
| Table or saved query on the canvas | FROM item with an alias | A second copy of a source is named `Customers_1`. A saved query is a Calcite `ViewTable` in the `queries` schema, named by its ID: `FROM "queries"."<id>" AS "Big orders"`. The name survives renames, and Calcite expands the view into a derived table in the target SQL |
| Join line | Equality condition in a `SqlJoin` ON clause | Created by dragging one field onto another; the source dragged from is the left side |
| Join Properties option 1, 2, 3 | `INNER`, `LEFT`, `RIGHT` join | Access's three option texts; the arrow points to the side that shows only matching rows. FULL OUTER is not offered in Design view; it is SQL view only |
| Several lines between two sources | AND of equalities in one ON clause | Compound key |
| No line between sources | `CROSS JOIN` | No warning, as in Access |
| Calculated field (standard SQL) with an alias | Select item `expression AS "alias"` | Default alias `Expr1`, `Expr2`… |
| `Table.*` | `alias.*` in the select list | No sort, criteria or total on it; add the field separately with Show off |
| Show off | Not in the select list | Still used in WHERE, HAVING and ORDER BY |
| Total: Group By | GROUP BY item | Criteria on the column go to HAVING |
| Total: Sum, Avg, Min, Max, Count, StDev, Var | Aggregate call, default alias `SumOfField` | Criteria go to HAVING on the aggregate. StDev and Var map to `STDDEV_SAMP` and `VAR_SAMP` |
| Total: First, Last | Not offered | Access documents the result as arbitrary; see decisions |
| Total: Expression | The expression as written, not grouped | For expressions that already contain aggregates; criteria go to HAVING |
| Total: Where | WHERE only; not selected, not grouped | Show is forced off, as Access refuses to show a Where column |
| Criteria rows | WHERE, or HAVING per the rows above: AND across a row, OR between rows | Any number of rows. As in Access, WHERE and HAVING are each OR-ed across the rows independently, so a row that has both Where and grouped cells is not kept together |
| Sort | ORDER BY, left to right across the grid | Hidden columns can sort |
| Unique Values | `SELECT DISTINCT` | Over the shown columns |
| Unique Records | No portable equivalent of `DISTINCTROW` | See decisions |
| Top Values `n` | `FETCH NEXT n ROWS ONLY` | Exactly n rows in sort order; ties are not added |
| Parameter `:name` in a criteria cell or expression | Named dynamic parameter, typed by the validator from where it is used | Prompted when the query runs; the same name used twice is one prompt |

**Join graph to join tree.** The canvas holds a graph; SQL needs a tree, which the mapper builds from the join lines and their arrows. As in Access, the graph is ambiguous when an outer join points toward an inner join, or two outer joins point toward each other. The mapper then refuses it with Access's message and Access's fix: build the first joins in a separate saved query and add that query to the canvas. Calcite does not derive outer-join meaning from a graph, so this rule is ours to implement.

**SQL to design.** An edited SQL view is parsed and validated, then mapped back. A query is representable when:

- it is a single `SELECT` over a tree of joins with column-equality ON conditions;
- its WHERE and HAVING are an OR of ANDs whose predicates each concern one select or criteria expression;
- its GROUP BY and ORDER BY items are expressions the grid can hold.

Anything else (subqueries, `UNION`, window functions, non-equality joins) opens in SQL view only, with the design view disabled. Its SQL is still validated, compiled and runnable.

**Round trip guarantee.** SQL that the designer wrote comes back as the same SQL: design → SQL → design → SQL is exact, character for character. The design in the middle can differ from the original only where two designs mean the same query (for example, a default alias typed out). `DesignRoundTripProperties` checks it over generated designs (jqwik, 300 per build): sources grown along the Northstar catalog's foreign keys, sometimes a second copy of a table or an unjoined source; columns that are fields, expressions, `Table.*` or aggregate expressions; every Total option the column's type allows; sorts, Show, aliases, Unique Values, Top Values and Output All Fields; and criteria cells of every form for the column's type, named parameters included. Each generated design must also compile. A failure is shrunk to a small design and kept as a fixed case in `SqlToDesignTest`, which also keeps the hand-picked designs.

**Meaning guarantee** (added 2026-12-14). The round trip proves the SQL consistent, not right: SQL that came back as itself could still mean something other than the grid. `DesignMeaningProperties` (in `engine.design`) checks that it does not, over the same generated designs (`NorthstarDesigns`, shared with the round-trip property): each design is compiled and run as Query Studio runs it, on SQLite (1,000 designs per build) and on PostgreSQL (400), and its rows are compared with the rows the grid means, worked out without the SQL by `GridMeaning` from the sample's own JSON. `GridMeaning` follows Access's grid rules and standard SQL: inner groups cross-joined and outer joins attached outward; criteria ANDed across a row and ORed between rows, Where cells to rows and the rest to groups independently; grouping by every Group By column, shown or not; Count, Min, Max, Sum, Avg, StDev and Var over non-null values; crosstab cells per heading; Unique Records as each shown-source row once; Unique Values, the sort (nulls where the database puts them: decided 2026-12-14, each database's own order, SQLite's first when ascending, as Access, PostgreSQL's last) and Top Values as rows or ceil(rows × p / 100). Rows are compared block by block of equal sort values, so hidden sorts count; where Top Values cuts into rows sorting alike, any of them will do. Coverage checks make every setting's values come up (each Total, both sorts, hidden sorts, Show, aliases, criteria on one and on several rows, criteria on totalled columns, parameters, Unique Values and Records, Top Values both ways, Output All Fields, crosstabs, outer joins, unjoined sources, second copies), and pairs of the query's properties with Totals on and off and with a sort. Each disagreement found is kept as an `@Example` in the same class. `GridSqlTest` (in `qs-server`, on both pages) checks the page's wiring of each setting: grids entered through the page give the compiled SQL of the same design.

Found and fixed this way: Top Values as a percentage with Unique Values counted the rows before removing duplicates (QUALIFY comes before DISTINCT; now `DENSE_RANK` numbers the unique rows); on PostgreSQL, criteria no row can meet failed to run (Calcite's empty VALUES has untyped NULLs; now each NULL is cast to its column's type), and SUBSTRING's whole-number arguments, bound as numeric in the preview, were refused (whole numbers of integer types now bind as integers); on SQLite, a crosstab's true and false columns came back as the text 'true' and 'false' under Top Values as a percentage (SQLite ignores those names in a subquery; they are written `true_` and `false_` there). On SQLite, groups whose variance was the same came out a little apart (Calcite's stand-in for VAR_SAMP and STDDEV_SAMP summed squares in floating point; now n·Σx² − (Σx)² over n(n − 1), exact in the top for whole numbers). On PostgreSQL, a criterion `IS NULL` on a one-row group's VAR_SAMP or STDDEV_SAMP found nothing (Calcite typed them, like AVG, never null over a column with no NULLs, and rewrote IS NULL as FALSE; the compiler's operator table is now Calcite's own with these two typed nullable). Unique Records with criteria on the outer table's field gave no SQL (Calcite's decorrelator, used only to find the fields a query reads, failed an assertion on the correlated field compared with a literal; the field trimmer now works on the correlated plan, keeping exactly the fields the correlation requires). Two differences were the user's to decide (2026-12-14): nulls sort as each database sorts them (PostgreSQL last when ascending, SQLite first), which the property expects; and LIKE minds case, as standard SQL's does, so SQLite's connections open with the driver's `case_sensitive_like`. Nothing is set aside.

**The build and the hunt** (2026-12-14). The build replays a fixed set of generated designs: each property has a fixed seed, so a build is repeatable, and work on something else is never stopped by an edge case found that day. Each fault found is kept as a named example, which the build always runs. Fresh random designs are the hunt's: `mvn -pl qs-engine test -Phunt` runs 20,000 new designs each through the meaning property on SQLite and on PostgreSQL and through the round trip (about 30 minutes). Unlike a property, a hunt does not stop at the first failure: it keeps each kind of failure once, with the shortest design that shows it and how often it came up, and reports them all at the end (`Hunt`). The first hunt, on 2026-12-14 after F1–F9 were fixed, found nothing in those 60,000 designs; the build's seeds are its seeds.

How `SqlToDesign` (in `engine.design`) maps SQL back:

- **Select items** become grid columns in order. A field keeps its alias only when it differs from the field name; an aggregate keeps it only when it differs from Access's `SumOftotal` style name; other expressions become calculated fields written in standard SQL by Calcite's own writer (`CellSql.text`), with an alias unless the name is the default `Expr1`, `Expr2`… (the default numbers only the expressions output without a name of their own, which is all the SQL shows; hidden expressions are not numbered); in a totals query an expression that contains an aggregate gets Total: Expression.
- **Criteria.** OR splits WHERE and HAVING into criteria rows; AND splits a row into predicates. The designer writes a row's conditions as one flat AND, a cell's own AND included, and brackets a cell's OR; rows are chained to the left. So a bracketed OR of conditions on one expression, inside a row or as a whole row, is one cell (`< 0 OR > 100`), and stays in a column of its own rather than being ANDed into a neighbouring cell. Each predicate goes into the first matching column to the right of the previous predicate's column, or into a new hidden column. Placing predicates left to right is what keeps the written-back WHERE clause in the user's order. In a totals query, WHERE predicates go to Where columns and HAVING predicates to Group By or aggregate columns.
- **GROUP BY and ORDER BY** items not on the grid become hidden columns, as Access shows them. A hidden Group By column goes just before the column of the next GROUP BY item, so GROUP BY is written back in the same order; a sorted hidden column for an aggregate keeps the aggregate as its Total. Sorts go onto existing columns when their priority matches the grid order; otherwise onto hidden sorted columns.
- **Joins.** Each equality in an ON condition becomes a join line; LEFT and RIGHT are read from which side of the condition the joined table is on.
- **SQL only, with a reason:** set operations (`UNION`, `INTERSECT`, `EXCEPT`), subqueries in FROM, window functions, non-equality or expression joins (Access's wording: "can't represent the join expression … in Design view"), `NULLS FIRST`/`NULLS LAST`, unqualified fields over more than one table, nested joins on the right, and `OFFSET`. `FETCH NEXT n ROWS ONLY` becomes Top Values `n`. SQL that does not parse is reported with the parser's message.

**Tracing back to the design.** `DesignToSql` parses each grid cell (each Field cell and criteria cell) on a line of its own (`DesignToSql.line`), by putting newlines before its text, so every `SqlParserPos` in the assembled query says which cell a node came from, and its columns are offsets in that cell's parsed text. When `DesignCompiler` has found the element at fault (see *Diagnostics*), it validates that element's probe again as the assembled tree, without writing it as text (`QueryCompiler.validate`; Calcite's Planner validates only after a parse, so it parses a constant query first, as `CalcitePositionsLearningTest` pins). The validator's position is then in the cell, and `CellSql.range` maps it back through the implied operand and `:name` markers to the characters the user typed.

## Criteria and expressions

Criteria cells and calculated fields hold **standard SQL**, parsed into Calcite `SqlNode`s by Calcite's own `SqlParser` with the canonical configuration, so the server validates and compiles them like any other SQL. Microsoft Access SQL syntax is not supported (decided 2026-11-28): no `"text"` strings, `#dates#`, `&`, `Yes`/`No`, `[Table].[Field]` brackets or Access functions.

**What users can type:** `'text'`, numbers, `DATE '2026-11-01'`, `TRUE`/`FALSE`, `"Table"."field"` names, `||`, and standard functions such as `CHAR_LENGTH`, `UPPER` and `CURRENT_DATE`. The one grid convention, taken from the Access designer, is the **implied left operand**: a criteria cell may leave out its column.

| Cell | Predicate |
| --- | --- |
| `>= 100` | `"Orders"."total" >= 100` |
| `'Completed'` (a bare value) | `"Orders"."status" = 'Completed'` |
| `> 100 AND < 300` | the column on each top-level AND/OR segment; BETWEEN's own AND is kept |
| `IN ('A', 'B')`, `NOT LIKE 'A%'`, `BETWEEN 1 AND 5`, `IS NULL` | the column as left operand |
| `CHAR_LENGTH("Customers"."name") > 10` | used as written: a complete predicate |

`CellSql` (in `engine.design`) finds the segments with a small lexer that respects quotes and parentheses, puts a placeholder where the column is left out, parses with Calcite, and puts the column's node in place of the placeholder. SQL mapped back to the grid is written as cell text with Calcite's own SQL writer, the column left out again.

**Wildcards.** `%` and `_`, as in standard SQL.

**Text comparisons** follow the target database's collation: SQLite's `=` and `LIKE` behave as SQLite defines them.

**Parameters** are written `:name` in a criteria cell, an expression or SQL view, typed by the validator from where they are used, prompted at Run and bound like any other value. A bare `?` is refused. See phase 3, item 7, for how names are carried through Calcite.

**Subqueries** are allowed in criteria (`> (SELECT AVG("price") FROM "Products")`) and validated against the same schema. Statements other than queries are refused.

**Errors carry positions.** Parse errors in a cell are reported against that cell (grid column and criteria row) with the characters at fault: `CellSql` builds the SQL it parses with a map back to the cell's text (the implied operand and `:name` markers shift positions), so the parser's position, extended over the tokens its message names, becomes a range in what the user typed. Validation errors carry their position in the canonical SQL.

## Compilation pipeline

Compilation takes the canonical `SqlSelect` to target SQL plus bind values using Calcite end to end: `Planner.validate`, `Planner.rel`, then `RelToSqlConverter` with the connection's `SqlDialect`.

1. **Configure.** One `FrameworkConfig` per compile: the connection's `Schema` as default schema and a parser config with exact-case identifiers. The validator uses Calcite's default conformance and standard operator table for every database; the dialect's conformance is used only when SQL is written (sorting by expression, for example). Offering only the functions a database has is planned, not built (see *Database dialects*). Two settings found in the spikes:
    - `SqlToRelConverter.config().withInSubQueryThreshold(Integer.MAX_VALUE)`: otherwise an IN list of 20 or more values becomes a join against `VALUES`.
    - NULL ordering comes from a `CalciteConnectionConfig` context with `defaultNullCollation` set to the dialect's collation. The `Planner` ignores the validator config's setting, and without this it writes `NULLS FIRST` the user never asked for.
2. **Validate.** `Planner.validate` resolves every name against the schema, derives every type, and enforces SQL rules: GROUP BY consistency, aggregate placement, DISTINCT with ORDER BY, operand types. Errors map to design elements through `SqlParserPos`.
3. **Convert.** `Planner.rel` produces a `RelRoot`. No cost-based optimisation is run: the target database optimises; we only need a faithful relational form.
4. **Parameterise.** Literal values from criteria become `RexDynamicParam`s typed from the validated tree, and the values are kept in a side list. See the decision below on where this step sits.
5. **Write target SQL.** `RelToSqlConverter` with the target `SqlDialect` turns the relational form into a `SqlNode`, which is unparsed with a fixed `SqlWriterConfig`. `SqlString.getDynamicParameters()` gives the order of the `?` markers, which orders the bind values.
6. **Normalise.** Line endings are forced to `\n` (Calcite writes the platform separator) so output is identical on every OS and golden tests are stable.

**Two SQL texts, two purposes.** The canonical Calcite SQL keeps the user's structure; it is what is saved, what `sql:parse` reads and what the user edits. The target SQL is what Query Studio hands on, and `RelToSql` may restructure it for the dialect: Calcite rewrote RIGHT JOIN as LEFT JOIN for SQLite, and writes DISTINCT as GROUP BY. The SQL tab shows the target SQL; clicking it opens the editor on the canonical SQL (decided 2026-11-29, replacing a separate "sent to database" view). *Copy SQL* and *Export* give the target SQL.

**The output is complete SQL.** The target SQL that `design:compile` returns is complete: every value is written in as a literal by the dialect, which escapes it, so the string runs as it is anywhere (`CompiledQuery.sql`). Query Studio's own preview runs use the same SQL with criteria values as bind parameters (`CompiledQuery.targetSql`).

**Where parameterisation happens (decided).** Both options use Calcite's own types:

| Option | For | Against |
| --- | --- | --- |
| A. Replace literals with `SqlDynamicParam` before validation | Validator infers each parameter's type from its context | A parameter with no typed context (`? = ?`) cannot be inferred |
| B. Validate with literals, then replace `RexLiteral`s after `SqlToRel` | Best error messages; types come straight from the literals | `SqlToRel` folds literal IN lists and ranges into `SEARCH` with a `Sarg`, which must be expanded first |

Decided: B, confirmed by spike 1 on IN, NOT IN, BETWEEN, NOT BETWEEN, LIKE, HAVING, booleans and dates, with identical rows in every case. Through the `Planner`, IN and BETWEEN arrive as `OR` and `AND` rather than `SEARCH`; `RexUtil.expandSearch` is kept as a safeguard for any `SEARCH` that `RelBuilder` simplification creates. Bind values are the literals' own values (`NlsString`, `BigDecimal`, `DateString`…), and each dialect's `ParameterBinder` binds them as its database needs: SQLite's as text, long, double, 0/1 or ISO date text, never `BigDecimal` (which its driver binds as TEXT); PostgreSQL's with their own types, dates as `java.time` values.

**Caching.** Dropped (decided 2026-12-05): compiled results are not cached. Unify runs saved queries; Query Studio compiles to give the designer feedback and for preview runs, where the canonical SQL changes with nearly every edit, so a cache would rarely be hit. It would also have to be cleared whenever the catalog or a saved query the query uses changes.

## Execution

The target database executes the generated SQL over plain JDBC on a read-only connection; Calcite plays no part at run time beyond supplying the parameter and result types it already derived.

- **Connections.** A pool per configured connection (Agroal, made when the connection is first used; `qs.pool.max-size`, default 8, and `qs.pool.acquisition-timeout`, default 5 s), whose connections are opened with the dialect's read-only properties; runs and catalog reads borrow from it (2026-12-06, `TargetPoolTest`). Credentials can still be given only in the JDBC URL; taking them from the secret store is planned. For SQLite the file is opened with `SQLITE_OPEN_READONLY`, so no statement can write and no missing file is created.
- **Typed binding.** Each bind value is bound according to its parameter's `RelDataType` through the dialect's `ParameterBinder`. The SQLite binder exists because the xerial driver binds `BigDecimal` as TEXT, and an untyped expression such as `SUM(x)` compared with TEXT never matches.
- **Preview vs the query.** The SQL view shows the query without a row limit. A preview run applies `Statement.setMaxRows(n + 1)` to detect truncation, so the SQL that runs is the SQL that is shown.
- **Bounds.** A statement timeout per connection, a maximum preview size, and a request body limit on the API.
- **Cancellation.** Each run has an ID; a cancel request calls `Statement.cancel()` on its running statement.
- **Result typing.** Result columns take their names and types from the validated `RelRoot` row type, not from driver metadata, so the result grid shows the same types as the design. Values are converted for JSON by type: booleans stored as 0/1 become booleans, integers beyond 2^53 and exact decimals are sent as strings, binary values as a size note.
- **No exports.** Result exports were dropped (2026-11-28): Query Studio designs queries, and the systems it hands SQL to run them.

## Security model

The server is the only party with database access, so everything that arrives from a client is treated as unverified until the server has parsed, validated and regenerated it. The rule is not that clients never send SQL: it is that no client text ever reaches the database verbatim.

| Threat | Control |
| --- | --- |
| Injected SQL in criteria, aliases or the SQL view | All text goes through `SqlParser`; the target SQL is regenerated by `RelToSqlConverter`, which quotes every identifier; values are bound as parameters |
| Statements other than SELECT | The parsed root must be a query (`SqlKind.QUERY` family); anything else is refused before validation |
| Access to objects a user may not see | Hidden objects are absent from that user's Calcite schema, so the validator rejects them as unknown |
| Unauthorised server or file access | Configured targets use IDs. Personal connections require a group grant, an uploaded SQLite file or an approved PostgreSQL endpoint. The server constructs JDBC URLs and generates file paths. |
| Writes through a valid-looking query | Read-only connections and database accounts with SELECT-only grants |
| Runaway cost | Statement timeout, preview row limit, request size limit, cancellation; per-user rate limits are deferred until there are other users (2026-12-05) |
| Untraceable use | Audit log of user, connection, canonical SQL hash, target SQL, row count, duration and outcome |

**Authentication and authorisation.** Users sign in through the organisation's identity provider using OpenID Connect (Quarkus OIDC). The designer page signs in through the browser with the authorization code flow and then calls the API with its session cookie; every other API client sends a bearer token, and an API call with neither gets 401, never a redirect to a login page. `SignInTenants` picks between the two: the page's own tenant (`web`) for the page and for API calls carrying its session cookie, the bearer-token tenant otherwise. The session cookie is `SameSite=Strict`, so a cross-site request never carries it; that closes the cross-site request forgery route that cookie sign-in would otherwise open. Permissions are granted per connection to groups: `use-roles` may see and design, `run-roles` may run. Narrowing them to schemas, tables or columns, and sharing saved queries, are deferred until there are other users; a saved query has an owner, and only its owner can open or run it. In dev mode alone, `DevSignIn` signs every request in as one configured user (`qs.dev.sign-in.*`, default `dev` with role `user`), so the page opens without the login page (decided 2026-12-07); it is built into the dev profile only (`@IfBuildProfile("dev")`), so production and the tests never contain it, and the tests keep signing in on the login page.

**Credentials.** Configured JDBC URLs can contain credentials and belong in protected deployment settings. Personal PostgreSQL credentials travel in a JSON request over HTTPS and are passed to the in-memory pool through its principal and credential APIs. The password field is cleared on submission. Connection lists and browser storage contain no passwords.

## Saved queries and schema drift

Saved queries live in the server's own database as canonical Calcite SQL plus layout, versioned on every save, and are re-validated against the live catalog whenever they are opened.

- **Store.** A table per entity (query, version; sharing is deferred) in a small application database (PostgreSQL), written in plain SQL through a pooled JDBC data source: no ORM (decided 2026-11-28). Flyway migrations own the schema. The application database is separate from the databases users query.
- **Versions.** Each save writes a new version with author and timestamp. Saves use optimistic locking: saving over a version someone else saved since you opened it is refused, and the newer version is offered instead.
- **Catalog fingerprint.** Each version records the fields it uses, with their types: Calcite's `RelFieldTrimmer` leaves a projection of just the used fields above each table scan, including fields used only in joins, criteria and sorts, and through saved queries. Opening a query (`GET /api/queries/{id}`) compares them with the current catalog and returns `drift`: a missing table, a missing field, or a changed type with the saved and current types. Added tables and fields are not drift.
- **Drift.** If a referenced table or column has gone or changed type, the query opens with the affected design elements marked and the validator's message attached; nothing is dropped silently. The user fixes it or opens it in SQL view.
- **Portability.** The saved text is Calcite SQL, so a query can be opened against another connection whose tables have the same qualified names, on any supported database. Between a database with schemas and one without, the names differ, so it does not open (see *Canonical query representation*).

## Workspaces and open queries

**Decided 22 December 2026. The Java and HTTP part was built on 23 December 2026. The tab strip is not built yet.** A workspace holds any number of open queries, shown as [tabs](FUNCTIONAL_DESIGN.md#open-queries-in-tabs). The server owns the workspace and every query in it. Both pages still open one query in each workspace. [What is still missing](#as-built) is listed below.

| Term | Meaning | Code |
| --- | --- | --- |
| Workspace | One database, one project scope and an ordered list of editors | `Workspaces.View`, stored in `workspace` |
| Editor | One open query: its grid or SQL, layout, unfinished SQL, base version, unsaved flag, prompt and revision | `Editors.View`, stored in `query_editor` |
| Project scope | The library that saved queries belong to: one project, or the standalone library | `RequestScope.project`. The column is `project` in `workspace` and still `workspace` in the older tables |

**Rules**

1. **Revisions.** Each editor keeps its own revision and command receipts. The workspace has a separate revision that changes only when a query is opened or closed or the database changes. An edit in one tab therefore never conflicts with an edit in another.
2. **Addressing.** Every command names its editor. The server does not record which tab is selected, so changing tabs writes nothing. The browser keeps the workspace ID and the selected editor ID in session storage, and no query content.
3. **One editor per saved query.** A unique index on workspace and query ID enforces it. Opening the query again returns the existing editor.
4. **No limit on editors.** Reading a workspace returns a summary of each editor. The full state is read when its tab is first selected. The 256 KiB request limit still bounds each change.
5. **Closing.** A close command lists the editors and their revisions, and marks those whose changes the user agreed to discard. If another listed editor is unsaved, or a revision has moved, the server closes nothing and returns the unsaved editors. The browser saves through the ordinary Save command, then repeats the close. Switching database follows the same rule once the new database is ready, and closes the editors and changes the connection in one transaction.
6. **Saved queries.** Saving or renaming a query updates the base version of its open editor in the same transaction. Delete is refused while an editor in the workspace has the query open. Other workspaces rely on the existing version conflict check.
7. **Runs.** Each run records its editor and revision. Closing the editor cancels its run. A user may run four queries at once, unless `qs.run.max-per-user` says otherwise, so that one user cannot take all eight connections in a database's default pool.
8. **Expiry.** The workspace expires, not the editor. A command in any tab renews them all, so a tab left untouched does not disappear while its owner works in another. `qs.workspace.retention` sets the time, 24 hours by default. This removes what a closed browser or a crash leaves behind. It does not keep unsaved work for later: the user saves or discards that on leaving (decided 23 December 2026).
9. **Two browser windows.** Each new window starts its own workspace. Duplicating a browser tab normally copies session storage, so both copies show the same workspace. The second write to one editor is refused as stale, and that page offers to load the current copy.

**Storage.** Flyway V9 adds `workspace` (ID, owner, project scope, connection ID, revision, expiry) and `workspace_command` for its receipts. `query_editor` gains a workspace ID, position, query ID and format number. The migration gives each unexpired editor a workspace of its own with the same ID, so a page that was open during the upgrade still finds its query. The old columns stay, so that the previous release can read the rows after a rollback. Locks are always taken in the order library, workspace, editor.

**HTTP contract**

| Method and path | Purpose |
| --- | --- |
| `POST /api/v1/workspaces` | Start a workspace on a database |
| `GET /api/v1/workspaces` | List the user's unexpired workspaces. The pages do not offer them for reopening |
| `GET /api/v1/workspaces/{id}` | Database, project scope, revision and editor summaries in tab order: ID, name, query ID and unsaved flag |
| `POST /api/v1/workspaces/{id}/editors` | Open a tab: empty, a saved query, or imported SQL. Returns the existing editor if the query is open |
| `GET /api/v1/workspaces/{id}/editors/{editorId}` | The editor's full state |
| `POST /api/v1/workspaces/{id}/editors/{editorId}/edits` | One change to the query: a grid edit, applied SQL, unfinished SQL, the layout, the title or the description |
| `POST /api/v1/workspaces/{id}/editors/{editorId}/commands` | Save, Save as, Revert SQL, Open (also an earlier version), Renamed, Cancel and Discard. `NEW` goes when the tab strip arrives: a new query is then a new editor |
| `POST /api/v1/workspaces/{id}/editors/{editorId}/runs` | Preview the server's copy of the query |
| `POST /api/v1/workspaces/{id}/commands` | `CLOSE` closes editors. Switching database follows in step 4 |

**Browser.** Draw only the selected tab and keep the others as data. The demo's `keepVisuals` and `restoreVisuals` in [workbench.js](../qs-ui/src/main/resources/META-INF/resources/js/ui/workbench.js) already save most of this state for one query. The session, the queue of unsent edits and the run become one per editor, so a failed write in one tab does not hold up another. Build the tab strip with Ant Design's tabs and the suite's theme, so that it works like tabs in the other products.

### As built

Only standalone queries use workspaces. Project and demo grids use the stateless `/api/v1/connections/{id}` routes until step 4.

- **State.** `query_editor` holds each open query as JSON with a format number. The state has the saved query and version, name, SQL draft, layout, grid, unfinished SQL, unsaved flag and any open prompt.
- **Changes.** Each change carries a command ID and the revision it expects. The server locks the rows, checks the revision, then stores the new state and a receipt in one transaction. Save writes the library version in the same transaction.
- **Retries.** A repeated command is answered from its receipt with the editor's current state, even after later commands. A used command ID with a different body, or an old revision, gets 409.
- **Prompts.** `NAME` and `UNSAVED` each carry a decision ID that the answer must repeat.
- **SQL.** The server writes the SQL from the grid it holds, for Save and for Run. Unfinished SQL is stored separately and blocks both until it is applied or discarded.
- **Rename.** A rename writes a library version of its own. The page then sends `RENAMED`, which moves the open query on to that version and keeps its unsaved changes. The server refuses it if the version has other content.
- **Expiry.** Starting a workspace deletes the expired ones, with their queries.
- **In the browser.** The page keeps the workspace ID and editor ID in session storage, in the form `workspace/editor`, and reads the editor again after a reload.

**Not built yet**

| Rule | Comes with |
| --- | --- |
| Refuse Delete while the query is open, and give an open query its new version in the same transaction as the rename (rule 6) | The tab strip |
| Switch database with several queries open (rule 5) | Step 4 |

These `/api/v1` routes work on a design or SQL sent with the request, not on a workspace:

| Method and path | Purpose |
| --- | --- |
| `POST /api/v1/connections/{id}/sql:parse`, `/design:compile`, `/choices`, `/edits` | Parse, compile, list field and total choices, or edit a grid |
| `GET /api/v1/connections/{id}/example` | SQL for the product example |
| `POST /api/v1/connections/{id}/runs` | Preview the SQL or table. `DELETE /api/runs/{runId}` stops it |

## Java use cases and HTTP boundary

**From the review of 22 December 2026. A1 to A3 and A7 to A10 were built on 23 December 2026.** These rules complete the split between `qs-server` and `qs-api`. The A numbers refer to the [review findings](IMPLEMENTATION_PLAN.md#review-findings--22-december-2026), which say when each is due.

### Save and Run use the server's copy (A1)

The server holds the only copy of an open query that counts. The browser says what the user did, and never sends the design or the SQL back to be saved or run.

- **Save** names the editor and revision, plus a query name when one is needed, and how the page shows the query. The server compiles the grid it holds. For a query that only SQL can show, it checks the stored text. A grid with a problem gets 422 with the diagnostics.
- **Save as.** `SAVE_AS` saves the work as a new query. After a version conflict, *Save a copy* uses it.
- **Run** is `POST /api/v1/workspaces/{id}/editors/{editorId}/runs` with a run ID, revision and parameter values. Closing the query stops its run. A user who already has `qs.run.max-per-user` runs gets `BUSY`, status 429.
- **Edits name only what changed.** `/edits` takes a grid edit, or SQL to replace the design, or unfinished SQL, the layout, the title or the description. New SQL gets new column IDs, so a late edit can't reach a column that has gone. SQL that can't be read gets 422 and changes nothing.
- **The server first.** The page shows a grid edit or applied SQL once the server has it. Layout, title and description show at once and are sent after. If the server refuses one of these, Save and Run send it again first, and stop if it is refused again.
- **Opening supplies the starting state.** A saved query, an earlier version or imported SQL opens as a grid. The page uses that grid and its column IDs. An empty query opens with the user's *Output all fields* option.

**Until step 4.** Project and demo grids have no editor, so they still send their design with each edit and their SQL to Save and Run. `POST /api/v1/connections/{id}/runs` accepts SQL for them, and otherwise serves the table preview.

### Every use case receives an actor (A2, A3)

Every use case receives a `RequestScope`: an `Actor` with the account's permanent ID, user name and roles, the project, and the request ID. `LibraryRequest` in `qs-api` builds it from the token. Nothing in `qs-server` reads the current request, so `AccessHeadlessTest` checks refusals without HTTP: no role, a role that may design but not run, another user's editor or personal connection, and a role removed between two commands.

### Work belongs to an account's permanent ID (A3)

A user name can change, and can later be given to someone else. Work is therefore owned by the token's `sub` claim, the ID that the identity provider never changes or reuses. This is the same for browser sign-in and bearer tokens. Dev sign-in has no token, so there the user name stands in for the ID.

- **Tokens.** `quarkus.oidc.token.audience` must match a bearer token's `aud` claim, and is the client ID by default. A token without `sub` is refused on both tenants. The server checks tokens itself and never asks the provider about one it can't read.
- **Names are only shown.** `query_version.author` keeps the name the author had when saving, for History and save conflicts. `audit_event` keeps that name in `user_name` and the permanent ID in `account`.
- **Earlier releases.** They stored work under the user name. Flyway V11 lists those names in `former_owner` and leaves the work where it is, because the server can't tell whose a name was. An administrator links each name to an account with `link_former_owner`, as the [README](../README.md#linking-earlier-work-to-accounts) describes. A name can be linked once. One account can have several names.
- **Personal databases.** The ID of a personal connection is derived from its owner, so it changes with the upgrade. `PersonalConnections` gives a linked account the earlier ID when a project file names it or queries are saved on it. Reconnecting the same database then finds them.

### Separate types for HTTP, Java and storage (A7)

A renamed field in one of the three does not change the other two.

- **HTTP.** `Contract` in `qs-api` holds the `/api/v1` request and response records and converts them.
- **Java.** The use cases take and return their own records. `ServerArchitectureTest` rejects Jackson in `application`.
- **Storage.** `StoredEditor` in `infrastructure` holds the stored form, with a format number. A newer release reads the older format. An older release that meets a newer format refuses it and keeps it.

### An enforced boundary (A8)

The use-case classes in `application` are the facade. There is no wrapper class.

- `ApiArchitectureTest` lists the server types that `http` may use. Any other type fails the build, and so does an entry that nothing uses. Java visibility can't enforce this, because server packages need some of these types public to each other.
- Sign-in is in `qs-api`'s `bootstrap` package. Only `bootstrap` may refer to `infrastructure`.

### Errors and contract tests (A9)

- **One error body.** Every refusal after sign-in has a code, message, request ID, diagnostics and whether a retry can help. `VERSION_CONFLICT` also names the newer version. The code decides the HTTP status.
- **Traceable request IDs.** The ID is assigned when the request arrives. It is in `X-Request-ID`, in every log line of the request and in the audit event. A request without a sign-in gets a plain 401, which carries the header too.
- **Contract tests.** `openapi.yaml` is written by hand. `ContractTest` calls every operation in it with one request that succeeds and one that is refused, checks both answers against the file, and compares its lists of allowed values with the Java enums.
- **Late retries (A10).** A retried command is answered from its receipt after later commands too, with the editor's current state.
- **Busy.** `BUSY`, status 429, refuses a run over the user's limit. Trying again later can help.

## Opening and switching databases

Both pages use the same workflow (F1, C1–C26). The start card and *File › Open* build their shortcuts from `GET /api/connections` and omit both reserved Northstar IDs, including the active sample. **Open database** groups authorised Northstar entries under **Demo databases**. Selecting one uses its existing connection ID and the usual unsaved-changes prompt without creating a personal target. The title bar's database button goes directly to *Open*. The browser remembers the last successfully opened connection ID for each account and checks it against the authorised list on each visit.

**Browser storage belongs to an account.** `GET /api/personal` returns `historyScope`, a SHA-256 hash of the account's permanent ID, and every key ends with it: `qs.connection`, `qs.options`, `qs.panelSizes`, `qs.navShut`, `qs.zoomFont` and `qs.recent` in local storage, and `qs.draft` in session storage. `qs.account` holds the scope used last. The page arranges itself with that account's settings, then replaces them if someone else has signed in. If the server can't name the account, the page uses the defaults and stores nothing. Settings that earlier releases saved without an account are not used.

**Recent files** stores up to ten connection IDs under `qs.recent.<historyScope>`. Both designers resolve names and dialects from the authorised connection list. History changes only after a successful manual open, Forget or Clear list. Closing a database leaves history intact. Automatic reopens and walkthroughs leave history alone.

Before switching, the page waits for any SQL edit being applied. An unparsed draft counts as an edit even when the grid has not changed. The user can return to the draft or discard it. Save stays unavailable for unfinished SQL so an earlier design cannot be saved in its place.

The page reads the target catalog and the user's saved queries in parallel. A modal dialog names the database and lets the user cancel. Only after both reads succeed does the page replace the active connection, filter saved queries by connection ID, clear the table search and open table tabs, start a fresh query and update the remembered ID. On failure the old workspace remains available, including any edits the user had agreed to discard. If automatic reopening fails, the page clears the failed preference and shows the chooser.

Cancelling dismisses the dialog immediately. The reads may finish in the background. The page checks the opening attempt and dialog state before accepting either result. Each successful visit has a distinct connection object, including a return to the same database. Catalog refreshes, table previews and saved query loads check that identity. A late source addition belongs to its original query and a preview result to its run ID.

### Personal connections

The **Open database** dialog offers personal SQLite and PostgreSQL connections to members of `qs.personal.roles`. The default is disabled in production. The server checks the role and owner on lookup, listing and removal. Each principal can register eight targets per server process. The application validates the catalog before publishing the connection. The original design remains open if validation fails. The existing unsaved-changes prompt precedes switching, so Cancel leaves the validated entry available in Open.

SQLite uses a server-generated temporary file. Sequential 192 KiB binary requests keep the ordinary 256 KiB request limit intact. The server checks the header, transfer ID, byte offsets and 64 MiB total limit. Each owner has at most one partial upload, replaced when another starts. Forget or orderly shutdown closes the pool and removes its copy. A crash can leave temporary files for the host to clean up.

PostgreSQL uses a structured host, port, database and username. Remote destinations require exact lowercase host and port entries in `qs.personal.postgresql-servers` and certificate verification. The optional loopback setting allows local development with mapped ports. Use read-only database accounts. These grants are independent of preconfigured target roles.

The personal ID includes the principal, dialect and either the SQLite content digest or the PostgreSQL target and username. It remains stable across display name or password changes. Saved queries remain in the application database after a connection is forgotten. Reconnect the same target to open them again. A changed file has a different identity. Personal connections and their pools are local to the server process. Multi-instance deployments need session affinity.

## Automated demo isolation

Both pages run the same [walkthroughs](IMPLEMENTATION_PLAN.md#automated-demo-coverage). The tour starts each scenario with a new query on the configured `northstar` sample. A successful catalog and saved-query load must precede every scenario. The switching walkthrough selects `northstar-secondary` in the Open database dialog when configured and authorised. A failed setup stops the run. Stop invalidates the pending connection attempt.

The page keeps the user's connection object, catalog, design, raw SQL and diagnostics, table documents, rendered results and pane settings in memory. The demo uses separate preview preferences and parameter values. Its connection changes do not replace the last database in browser storage. Restoring the retained workspace requires no database read.

The tour records the ID from each successful query creation. During the tour the designer filters saved queries to that set. Rename and Delete follow the same ID across name changes. The tour waits for in-flight saves and removes surviving IDs on completion, error or Stop. A failed deletion identifies the ID in the results panel. Server authorisation and auditing apply as usual. Closing the browser process or losing a create response can interrupt cleanup. No name-based cleanup is attempted.

## API contract sketch

This section covers the original `/api` routes. The `/api/v1` routes are listed under [Workspaces and open queries](#workspaces-and-open-queries).

The API exchanges two things: the design view (UI-shaped, derived) and canonical SQL (the query itself). Every endpoint that runs or saves a query takes canonical SQL and re-validates it; none assumes an earlier compile happened.

| Method and path | Body | Returns |
| --- | --- | --- |
| `GET /api/connections` | | Authorised targets including ID, name, dialect and personal flag |
| `GET /api/personal` | | Whether the current user can add a connection |
| `POST /api/personal/sqlite` | File chunk with name, upload UUID, offset and total in query parameters | 202 for intermediate chunks, connection info on completion |
| `POST /api/personal/postgresql` | Name, host, port, database, username and password | Validated connection info |
| `DELETE /api/personal/{id}` | | Forget an owned personal connection |
| `GET /api/connections/{id}/catalog` | | Tables and views, each with its name, qualified name and kind (`TABLE` or `VIEW`), and `notices`, such as a schema it does not show. Fields are not listed (F2): they come with `design:add-source` |
| `POST /api/connections/{id}/design:compile?revision=n` | Design view + layout | Canonical SQL, complete target SQL (values written in, parameters kept as `:name`), result row type, parameters with types, diagnostics on the element at fault; `revision` as sent, so the page uses only an answer for the design it has now. A crosstab with its parts and no Column Headings is compiled with its Column Heading's values in the data under its WHERE criteria, sorted, each as a SQL literal (`'Shipped'`, `3`, `DATE '2026-11-01'`), at most 200, and the answer's `columnHeadings` lists them; or a diagnostic says why they can't be read: criteria with parameters, more than 200 values, no right to run queries. Reading them is audited as a run (`COLUMN_HEADINGS`) |
| `POST /api/connections/{id}/design:add-source` | The design's sources and joins, and a `table` by qualified name (`["public", "Orders"]`, or `["Orders"]` where there are no schemas) or a saved `query` ID | The new source with its alias (`Customers_1` for a copy, the name for a saved query), the joins drawn automatically, and the source's fields with their types, whether each alone is the primary key (`key`) and whether it may be empty (`nullable`). With no design, it gives a source's fields, as the page does for cards rebuilt from SQL |
| `POST /api/connections/{id}/sql:parse` | Canonical SQL | Design view, or `representable: false` with the reason; diagnostics. SQL that does not validate answers 422 with its diagnostics and, when it reads as a design, with that design too, so a saved query whose fields have since changed still opens in the designer |
| `POST /api/connections/{id}/runs` | Run ID (a client-chosen UUID), canonical SQL or saved query ID and version, preview size, parameter values by name | Columns with types, rows, truncated flag, duration. 409 if cancelled, 504 if stopped at the timeout, 502 if the database fails or cannot be reached |
| `DELETE /api/runs/{runId}` | | Cancels a running statement: 204 for the user who started it, 404 for anyone else |
| `/api/queries`, `/api/queries/{id}/versions` | Name, description, canonical SQL, layout, base version | Saved query CRUD with optimistic locking; opening a query also returns its drift |

**Design view, as built (`DesignJson`).** Join types use Calcite's `JoinType` names (`INNER`, `LEFT`, `RIGHT`), and a LEFT join preserves its `left` source, so the meaning is explicit. Columns are sent as `{id, table, field}` for a field (`"*"` for all fields) or `{id, expression}` for a calculated field in standard SQL, with optional `alias`, `total`, `sort` (`ASC`/`DESC`), `show` and, in a crosstab, `crosstab` (`ROW_HEADING`, `COLUMN_HEADING` or `VALUE`; none for *(not shown)*). `total` is one of `GROUP_BY` (the default), `WHERE`, `EXPRESSION`, `SUM`, `AVG`, `MIN`, `MAX`, `COUNT`, `STDEV` or `VAR`. Criteria are rows of cells keyed by column ID, any number of rows, each cell standard SQL with the column optionally left out. Parameters are not sent: `design:compile` finds them in the cells and returns them with their types. Description is stored with the saved query, not in the design. Query properties: `totals`, `uniqueValues`, `uniqueRecords`, `topValues` or `topPercent`, `outputAllFields`, `parameterTypes`, `crosstab` and `columnHeadings` (SQL literals).

```json
{
  "sources": [
    {"alias": "Customers", "table": ["Customers"]},
    {"alias": "Orders", "table": ["Orders"]}
  ],
  "joins": [
    {"type": "LEFT",
     "left":  {"source": "Customers", "column": "customer_id"},
     "right": {"source": "Orders", "column": "customer_id"}}
  ],
  "columns": [
    {"id": "c1", "table": "Customers", "field": "country"},
    {"id": "c2", "table": "Orders", "field": "total", "alias": "revenue", "total": "SUM", "sort": "DESC"},
    {"id": "c3", "table": "Orders", "field": "order_date", "total": "WHERE", "show": false}
  ],
  "criteria": [
    {"c1": "<> 'Italy'", "c3": ">= :StartDate"},
    {"c1": "'Italy'", "c2": "> 400", "c3": ">= :StartDate"}
  ],
  "totals": true,
  "uniqueValues": false,
  "topValues": null,
  "outputAllFields": false
}
```

**Calls.** Run IDs are chosen by the client, so a run can be cancelled while its request is still waiting. The designer page calls the API with its session cookie; every other client sends a bearer token from the identity provider (see *Authentication and authorisation*). Connections are granted to groups by `use-roles` (see, design) and `run-roles` (execute); with none configured nobody has access, and a connection a user may not use answers 404, the same as one that does not exist. A run names either `sql` or a saved `queryId` with an optional `version` (the latest when omitted), never both; a saved query that is not the user's, is saved for another connection, or has no such version answers 404. The saved SQL is compiled again on every run, and the audit event records the query ID and version.

**Diagnostics.** Each diagnostic names its design element (`source` with its alias, `join` with its position, `column` or `cell` with column ID and row, `design` for the design as a whole, or `sql`), a severity and a message; `sql` diagnostics carry a range in the canonical SQL. A validation error in compiled design SQL is traced to its element by compiling smaller probes taken from the design (each source, the joins one by one, each column, each criteria cell); only an error no single element causes is reported as `sql`. A `cell` or `column` diagnostic for a cell that cannot be parsed carries the characters at fault as `line` 1, `startColumn` and `endColumn` (1-based, end inclusive, as for `sql`), and the page underlines them. A validation error traced to a typed cell carries its range the same way (see *Tracing back to the design*); a field chosen from a card is not typed SQL and has none. The same structure serves design errors, validation errors and schema drift.

## Database dialects

A database is supported by one `DialectSupport` bundle in `engine.dialects`; the compiler and the design-to-SQL mapping do not change when a database is added. Adding PostgreSQL did change the catalog, the canvas, the API and the page, because they assumed a database without schemas (see *Phase 5 status*).

| Part | What it provides |
| --- | --- |
| `SqlDialect` | Calcite's built-in dialect for the database, subclassed only to correct behaviour (below) |
| Conformance and operator table | Which SQL forms and library functions the database accepts, so the grid offers only those. Planned, not built: every database is validated with Calcite's standard operator table, and a function the database lacks fails when it runs |
| `ColumnTypeResolver` | JDBC metadata to `RelDataType`, correcting what the driver reports |
| `ParameterBinder` | `RelDataType` and value to the driver's `setXxx` call |
| Catalog rules | System objects to hide; how schemas map to Calcite sub-schemas |
| Connection opener | Read-only connection set-up for the driver |
| Golden tests | The shared suite of canonical SQL queries compiled and run against a real instance, with golden SQL per database |

**SQLite first.** Calcite 1.42 ships `SqliteSqlDialect`. SQLite has no strict column types, so the type resolver applies SQLite's affinity rules and recognises conventional names for booleans and dates.

**PostgreSQL (phase 5).** Calcite's `PostgresqlSqlDialect`, corrected in `QueryStudioPostgresqlDialect`; `PostgresqlColumnTypeResolver` maps pgjdbc's standard type codes; `PostgresqlParameterBinder` binds each value with its own type, dates and times as `java.time` values; the `pg_*` schemas and `information_schema` are hidden; connections open with `readOnly=true` and `readOnlyMode=always`, so every transaction is read-only. Tested against PostgreSQL 18 (`postgres:18-alpine`) through Testcontainers, with pgjdbc 42.7.14. What Calcite and the driver do is pinned in `CalcitePostgresqlLearningTest` and `PostgresDriverLearningTest`.

**Pitfalls already found** with Quarkus 4.0.1, Calcite 1.42.0, sqlite-jdbc 3.54.1.0 and Java 25, all of which build and run together:

| Pitfall | Effect | Handling |
| --- | --- | --- |
| `SqliteSqlDialect` sorts by ordinal (`ORDER BY 3`) | Sorting on a hidden column pushes ORDER BY into a subquery, where order is not guaranteed | Dialect subclass whose conformance returns `isSortByOrdinal() = false`; Calcite then writes `ORDER BY SUM("total")` |
| `SqliteSqlDialect` reports RIGHT JOIN unsupported | `RelToSql` swaps sides and writes LEFT JOIN | Correct as is; the target SQL view shows it |
| DISTINCT written as GROUP BY | Target SQL differs from the user's structure | Correct as is; the canonical SQL view keeps DISTINCT |
| Calcite writes the platform line separator | Different SQL text on Windows | Normalise to `\n` |
| xerial binds `BigDecimal` as TEXT | `SUM(x) > ?` never matches | SQLite `ParameterBinder` binds integers as long, others as double |
| SQLite stores dates as ISO-8601 text | `java.sql.Date` would bind as a number | Type resolver maps SQLite date names to Calcite `DATE` (full validation); the binder binds dates as ISO text |
| `SqliteSqlDialect` writes `DATE '2026-11-01'` | SQLite rejects it as a syntax error | Dialect subclass overrides `unparseDateTimeLiteral` to write `'2026-11-01'` |
| `Planner` ignores the validator's NULL collation | `NULLS FIRST` written where the user sorted plainly | `CalciteConnectionConfig` context with `defaultNullCollation` = the dialect's |
| IN lists of 20+ values | Turned into a join against `VALUES` | `withInSubQueryThreshold(Integer.MAX_VALUE)` |
| Quarkus 4 uses Jackson 3 | Missing primitive fields in request bodies are rejected | API DTOs use nullable fields with explicit defaults |
| SQLite has no `STDDEV_SAMP` or `VAR_SAMP` | StDev and Var totals fail at the database | Calcite's `AggregateReduceFunctionsRule` (in a `HepPlanner`) rewrites only the aggregates the dialect declares unsupported into SUM and COUNT arithmetic |
| `SqliteSqlDialect` declares only COUNT, SUM, MIN and MAX supported | AVG would be rewritten needlessly | Dialect subclass declares AVG supported |
| `SqliteSqlDialect` writes `CAST(x AS VARCHAR CHARACTER SET "ISO-8859-1")`, and Calcite rewrites COALESCE on text into such a cast | SQLite rejects it: CAST to VARCHAR and COALESCE on text failed at the database (found by a phase 6 spike, 2026-12-12) | Dialect subclass overrides `getCastSpec` to write text types as `TEXT` |
| SQLite has no `EXTRACT` | EXTRACT in a cell failed at the database (same spike) | Dialect subclass writes EXTRACT of YEAR, QUARTER, MONTH, DAY, HOUR, MINUTE, SECOND, DOW and DOY with `strftime`; other units fail at the database |
| Calcite types AVG, STDDEV and VAR of integers as integers | Averages truncated (113 instead of 113.39), though the databases return fractions | `AverageTypeSystem` overrides `deriveAvgAggType`: whole-number arguments give DOUBLE |
| A `:` in a path (`design:compile`) sent as `%3A` | The request does not reach the endpoint | Clients send the colon unencoded (browsers do); REST Assured tests use `urlEncodingEnabled(false)` |
| JAX-RS picks the resource class by its longest literal path first | A method under `/api` is hidden by a class at `/api/connections/{id}` | One class per path prefix |
| A Quarkus restart (another test profile) uses a new class loader | `DriverManager` finds no SQLite driver | The test resource initialises the driver class in its own loader |
| Dev Services start a Keycloak container in tests | 30 s per test run | Disabled in the test profile; tests use the WireMock identity provider |
| `quarkus-flyway-postgresql` 4.0.1 no longer brings `quarkus-flyway` | No migration runs | Depend on `quarkus-flyway` explicitly |
| `PostgresqlSqlDialect` sorts an aggregate by ordinal (`ORDER BY 2`) | Sorting on an aggregate that is not selected pushes the query into a subquery | Dialect subclass with `isSortByOrdinal() = false`, as for SQLite |
| `PostgresqlSqlDialect` declares only COUNT, SUM, MIN and MAX supported | AVG, StDev and Var would be rewritten into SUM and COUNT arithmetic, though PostgreSQL has them | Dialect subclass declares AVG, STDDEV and VAR supported |
| pgjdbc reports `boolean` as `BIT`, `timestamptz` as `TIMESTAMP`, and unbounded `text` and `numeric` with sizes 2147483647 and 131089 | Booleans typed as bits; a DECIMAL precision Calcite refuses | Type resolver: `bool` is BOOLEAN, `timestamptz` TIMESTAMP WITH LOCAL TIME ZONE, the "no limit" sizes are dropped |
| A text parameter does not compare with a `date` column in PostgreSQL ("operator does not exist") | A date criterion fails at the database | PostgreSQL binder binds dates and times as `java.time` values |
| PostgreSQL reports primary-key columns NOT NULL | Calcite writes `COUNT(*)` for the count of a column that cannot be null | Correct as is: the same rows; the canonical SQL keeps `COUNT("order_id")` |
| In `getColumns` the table name is a pattern, and `_` matches any character | `line_items` would also read the columns of `lineXitems` | The reader keeps only rows whose schema and table are the ones asked for |
| SQLite allows a foreign key to a table created later; PostgreSQL does not | The Northstar loader failed on PostgreSQL | The test kit creates each referenced table first |
| Playwright runs a test's regular expression in the browser | `Pattern.quote` (`\Q…\E`) matches nothing in JavaScript | Escape by hand |
| Class files from a newer JDK left in `target/` | Tests fail with "class file version 71.0" after moving to Java 25 | `mvn clean` once; the enforcer plugin now requires Java 25 |

## Testing strategy

Every compiled query is tested by running it on a real database and comparing the rows with a hand-written reference query; checking SQL text alone is not enough. Every test at every level below is written before the code it tests, as the delivery plan requires.

| Level | What it proves | How |
| --- | --- | --- |
| Design mapper | Design → SQL → design returns the same design | Property tests over generated designs, plus fixed cases for outer-join trees and ambiguous graphs |
| Criteria | Implied operands, normalisation, rejected syntax, error positions | Table-driven unit tests |
| Compiler golden SQL | Target SQL per dialect is stable and readable | Golden files per dialect; a change is a reviewed diff |
| Semantic equivalence | Compiled query returns the same rows as a hand-written reference | Both run against the sample database; results compared |
| Dialect conformance | The shared suite passes on each supported database | `SharedSuiteTest` runs 19 queries on SQLite and PostgreSQL, both parameterised and as complete SQL. Each result must match a hand-written reference query on the same database. The expected SQL lives in [the engine's golden files](../qs-engine/src/test/resources/golden). A missing or changed file fails the test and writes the generated SQL to `qs-engine/target/golden/` for review. |
| Security | Injection attempts, non-SELECT statements, hidden objects, oversized inputs | Negative tests at the API |
| Use cases | Workflows, revisions, retries and refused access without HTTP | JUnit on `qs-server` with real databases. Refused access is not covered yet (A2) |
| API | Contracts, diagnostics, limits, cancellation | Quarkus tests with REST Assured. Responses are not yet checked against `openapi.yaml` (A9) |
| UI | The UI concept's behaviours end to end | Browser tests driven through the real API |

The Northstar sample data from the prototype is generated into each test database, and the prototype's three starter queries are the first acceptance cases.

## Decisions needed and risks

All decisions are made. On 2026-11-28 Microsoft Access SQL syntax and semantics were dropped: cells hold standard SQL and results are what the target database returns. The designer keeps the Access query designer's workflow (canvas, grid, Total row, join rules).

| Decision | Outcome | Status |
| --- | --- | --- |
| Wildcards in Like | `%` and `_`, standard SQL | Decided |
| Access SQL syntax in cells | Dropped 2026-11-28: standard SQL, with only the grid's implied left operand kept | Decided |
| Where parameterisation happens | After `SqlToRel`; confirmed by spike 1 | Decided |
| Criteria on Group By columns | As Access: HAVING; a Where total puts criteria in WHERE | Decided |
| Java version | Java 25, the current LTS and the version Quarkus 4 recommends (changed 2026-11-28 from Java 27: Hibernate 8 and Quarkus did not support 27 with final releases). The enforcer plugin requires it | Decided |
| Application database for saved queries | PostgreSQL, plain JDBC and Flyway; no ORM | Decided |
| Where Quarkus is used | Only in `qs-api`, the REST layer and application launcher | Decided |
| Frontend technology | The suite's shared stack, including React, TypeScript and Ant Design, with Unify's look and feel. See the [shared baseline](IMPLEMENTATION_PLAN.md#shared-production-baseline--1) | Decided 2026-12-23 |
| Queries open at once | As many as the user wishes, each in its own tab, on one database at a time. See [Workspaces and open queries](#workspaces-and-open-queries) | Decided 2026-12-22 |
| First and Last totals | Access returns an arbitrary row of the group (stored order); its own docs call the result arbitrary, and the query's sort does not control it, because in a totals query the sort orders groups, not the rows inside one | Decided 2026-11-28: left out. The earlier "explicit order required" had no order to use, because the query's sort cannot supply it. Min and Max cover the reliable uses, as Access experts advise |
| Unique Records (`DISTINCTROW`) | Jet-only. Options: leave it out with the property shown disabled and explained, or emulate with a semi-join where the shown fields come from one source | Decided 2026-11-28: left out at first. Reopened 2026-12-12 and decided after a spike: the shown source is the only source in FROM, and the others go in a correlated `EXISTS` with their joins to it and all the criteria (`SELECT … FROM A WHERE EXISTS (SELECT * FROM B … WHERE B.k = A.k AND …)`). Calcite writes it as written. Only when every shown field comes from one source and its joins to the others are inner; otherwise refused with the reason. SQL view reads the form back as Unique Records (G36). *Built 2026-12-12:* also refused for a totals query, Output All Fields and a shown or sorted expression; with one source it changes nothing, as in Access. The compiler's prompts, bound values and field references now see inside a subquery |
| Case of text comparisons | Follow the target database (changed 2026-11-28 from "emulate Access") | Decided |
| A database schema named `queries` | Not shown and not usable, with a notice saying why; in SQL `queries` means the user's saved queries | Decided 2026-12-06 |
| Tables in a database with schemas | Named by schema and table, `"public"."Orders"`, one Calcite sub-schema per schema; not bare names in a default schema, whose meaning would change with the default | Decided 2026-12-05 |
| Types of parameters | Standard SQL types a parameter from its use; Access makes every undeclared parameter text and lets the Query Parameters dialog declare a type. Decided 2026-12-12 after a spike: a parameter is typed by its use, as built (G12), unless the Parameters dialog declares a type (G37). A parameter with no typing use, such as one alone in a Field cell, is VARCHAR (R14). Declared types are saved beside the SQL in the layout, not in it; the compiler applies them as a `CAST` at each use, so the canonical SQL keeps `:name` as typed and the target SQL shows each type | Decided 2026-12-12 |
| Order of a totals query's results | Access's engine returns groups sorted by the Group By columns even without a sort; standard SQL promises no order. No sort is added that the design does not ask for | Decided (recorded 2026-12-12) |
| Top Values as a percentage (G30) | Decided 2026-12-12 after a spike. Canonical SQL: `QUALIFY (ROW_NUMBER() OVER (sort) - 1) * 100 < COUNT(*) OVER () * p`, with the query's own ORDER BY as the window's. Calcite writes it as a subquery for SQLite and PostgreSQL. It returns ceil(rows × p / 100) rows: rounding up, as Microsoft's SQL Server documents for `TOP … PERCENT`, since Access documents none. The integer comparison needs no `CEIL`. *p* may have decimals; Access's 0–1 form is converted to a percentage when typed. SQL view reads exactly this form back as Top Values *p*%; any other `QUALIFY` stays SQL only | Decided 2026-12-12 |
| Crosstab SQL (G35) | Decided 2026-12-12 after a spike. Canonical SQL: the row headings, then one `AGG(CASE WHEN heading = 'v' THEN value END) AS "v"` per column heading, grouped by the row headings; Calcite keeps it. SQL view reads it back as a crosstab when every column after the row headings has that form with the same heading and value. The SQL is fixed, so its columns are too. When a crosstab is complete and has no Column Headings, each compile reads the heading's distinct values (one `SELECT DISTINCT`, sorted) and writes the SQL with them, as Access reads them each time it runs; the property stays empty and shows them greyed, and *Fill from data* puts them in it to be edited. The SQL written, and saved, names the values there were then: a system running the saved SQL later gets no column for a newer value. The saved layout records `headingsFromData`, so the query reopens reading them again. *Changed 2026-12-17:* the designer used to read them once into the property, by a separate `design:column-headings` call, which let a late answer overwrite headings typed meanwhile. Count leaves 0 in an empty cell where Access leaves it blank. *Built 2026-12-12:* the Column Heading is not grouped, and its criteria go to WHERE; a crosstab may have no GROUP BY when its row headings are all totals; the headings read from the data are those the crosstab's WHERE criteria keep, nulls left out | Decided 2026-12-12 |
| Column properties (G31) | Description, Format, Decimal Places and Caption are not SQL. They are saved in the layout map with the card places, keyed by column, and the results preview applies them; the SQL does not change. Format offers Access's named formats first (General Number, Currency, Fixed, Standard, Percent, Scientific; General Date, Long Date, Medium Date, Short Date, Long Time, Medium Time, Short Time; Yes/No, True/False, On/Off); Access's custom format strings come later | Decided 2026-12-12 |
| Expression Builder's functions (G27) | Decided 2026-12-12 after a spike. The Builder offers standard functions in groups: Text, Numbers, Dates and times, Conversion and conditions, and Aggregates. Each dialect bundle lists the ones its database cannot run, and a test runs every function the Builder offers on each database. The SQLite dialect writes VARCHAR casts as `TEXT`, which fixes CAST and COALESCE everywhere (a bug), and EXTRACT as `strftime`; OVERLAY is not offered on SQLite. The list comes from a `GET …/functions` endpoint per connection | Decided 2026-12-12 |

**Top Values** is `FETCH NEXT n ROWS ONLY`: exactly n rows in sort order. Access's "including ties" and the saved-query property that carried it were removed on 2026-11-28 with the rest of Access's SQL semantics.


## Delivery plan

These earlier phases and test-first rules supply evidence for the [active implementation order](IMPLEMENTATION_PLAN.md#implementation-order).

For work after phase 6, follow the [production implementation plan](IMPLEMENTATION_PLAN.md). The section below records the original build sequence and decisions.

No code is written until this document and the UI concept specification are signed off; after that, spikes retire the riskiest unknowns before the core is built on SQLite.

**Methodology: strict test-driven development.** From phase 2 onward, every change to production code follows the same cycle, with no exceptions for glue code, configuration or bug fixes:

1. **Red.** Write one small test for the next behaviour and watch it fail for the expected reason.
2. **Green.** Write the least production code that makes it pass, with every other test still passing.
3. **Refactor.** Improve the design with all tests green, then start the next cycle.

- No production code exists without a failing test that demanded it.
- A bug is fixed by first writing a test that reproduces it.
- Spike code from phase 1 is throwaway: it answers its question and is deleted, and the production version is rebuilt test-first. Spike tests that only check how Calcite, SQLite or a driver behave are kept as learning tests in `qs-testkit/src/test/java/dev/mars/querystudio/testkit/learning/`; they guard library upgrades.
- The testing strategy's levels are written first: the golden file, the reference query or the property exists before the code that satisfies it.
- Reviews check the order: the failing test is committed before the code that makes it pass.

![Delivery plan: seven phases, each closed by a gate](images/delivery-plan.png)

The UI is built after the API exists, and the second database comes last because its purpose is to prove that adding a database changes nothing in the core. (It did change the core where tables are named, because the core assumed a database without schemas; see phase 5.) Durations are not estimated here; they follow from the spikes.

**Phase 1 status (2026-11-28): complete.** Four spikes ran: bind parameters, Access criteria parsing (added after the Access research), join graph to join tree, and SQLite semantics. All four answered yes; findings and the design changes they caused are in [spike results](archive/spike-results.md). The spike code is deleted and 27 learning tests remain. Phase 2 builds the core on SQLite, test-first.

**Phase 2 status (2026-11-28): core pipeline, SQL → design, Top Values and mixed criteria rows complete, 185 tests green.** Built test-first: `qs-testkit` (Northstar SQLite), `engine.dialects` (SQLite type resolver, corrected dialect, parameter binder, `DialectSupport`), `engine.catalog` (Calcite schema with keys and foreign keys), `engine.compiler` (canonical SQL → parameterised SQLite SQL), `engine.design` (Access criteria, join tree, design view → canonical SQL) and `engine.execution` (typed results, row limit, timeout, cancellation). All three starter queries run end to end from a design. Edited SQL maps back to a design, or stays SQL only with a reason. Top Values `n` returned rows tied with the n-th, as Access does (removed later on 2026-11-28 with Access's SQL semantics; Top Values is now exactly n rows, and the criteria parser now reads standard SQL). Criteria rows that mix Where and grouped columns split into WHERE and HAVING independently, as Access does. First and Last are left out of the Total row (decisions table). Top Values `n%` was dropped (2026-11-29): it waited on Access's rounding rule, and Access semantics were later removed; Calcite does not write `FETCH … PERCENT`, so it would need a rule of our own.

**Phase 3 status (2026-11-28): designer backend complete, 291 tests green.** `qs-server` runs on Quarkus 4.0.1 and Java 25. Built test-first: sign-in (OIDC bearer tokens), the connection list, the catalog, `design:compile`, `sql:parse`, runs with row limits, timeouts and cancellation, read-only target connections, per-connection permissions, saved queries with versions and conflict detection (PostgreSQL 18, plain JDBC with `SELECT … FOR UPDATE`, Flyway), and the audit log (every run attempt, including refused, invalid, cancelled and failed ones, each in its own transaction). Phase 3 also fixed two compiler gaps found through the API: StDev and Var now run on SQLite, and Avg, StDev and Var of whole numbers come back as fractions. Access SQL syntax and semantics were then removed (case folding, Top Values ties, Access criteria syntax): cells hold standard SQL. Saved queries then ran by ID and version, and `design:compile` returns complete target SQL with its values written in.

**Phase 3 re-planned (2026-11-28) around the designer.** Query Studio is a designer whose output is SQL, so the rest of the phase was the backend the designer needs:

1. **Adding a source** (done). `design:add-source` names a second copy `Customers_1` and draws inner joins from foreign keys, from the referenced table; between tables with no foreign key, Access's AutoJoin rule (same name and type family, one side the single-column primary key). AutoJoin is never used with views or saved queries, and a further copy of a table draws no joins (Access's behaviour here is unverified; the user joins a copy by hand).
2. **Errors on the element at fault** (done), as in *Diagnostics*. Ambiguous outer joins are reported on the source where they meet, in Access's words.
3. **Type rules** (done). A join line between fields of different type families is refused ("Type mismatch in expression."); Sum, Avg, StDev and Var are refused on fields that are not numbers. Calcite's `SqlTypeUtil.isComparable` cannot be used for joins: it accepts text against numbers and dates because it allows implicit casts (a learning test records this).
4. **A saved query as a source** (done), as a Calcite view; a saved query may use another, and one that uses itself is refused. A saved query that asks for parameters is a source too (see 7).
5. **Drift check** (done), from the catalog fingerprint.
6. **Query properties** (done). Output All Fields writes each source's `Table.*` before the grid's shown fields and is refused in a totals query. A bare `*` in SQL view comes into the grid as a `Table.*` column per source, in FROM order, where it stands (decided 2026-12-07; it used to reopen as Output All Fields, which left the grid empty for `SELECT *`). Writing Output All Fields as the same stars keeps the round trip exact; a saved query with it set reopens with the columns instead of the property, meaning the same. Description is stored with the saved query, not in its SQL.
7. **Parameters** (done; syntax decided 2026-11-28). A parameter is written `:name`, standard SQL's host-variable form, in criteria cells, expressions and SQL view; a bare `?` is refused. Calcite's parser knows only positional `?` markers, so `NamedParameters` turns names into markers before parsing and back after Calcite writes SQL, using the marker order Calcite reports (`SqlString.getDynamicParameters()`); quoted text and comments are never touched. The designer parses each cell on its own, so each parse numbers its markers from 0 and numbers cannot tell them apart; a parsed marker therefore keeps its name (`NamedParameters.Param`, a `SqlDynamicParam` that Calcite writes as `:name` and that equals another of the same name). Nothing is shared between compiles (2026-12-05; before, a process-wide name-to-index list grew with every name ever used). Calcite's validator types each parameter from where it is used; the same name used twice is one prompt, and a name used as two kinds of type is refused. The complete target SQL keeps `:name` for the system that runs it. `design:compile` lists the parameters with their types; a preview run takes `parameterValues` and refuses a missing value or one of the wrong type, naming the parameter. A saved query with parameters can be used as a source (2026-12-05). Calcite expands a view by parsing its SQL with its own parser, so the view holds its SQL with `?` markers, and Calcite numbers them from 0 again, as it numbers the query's own (learning test `CalciteViewParametersLearningTest`). Each compile therefore keeps a register of marker names (`ParameterNames`) and passes it to the views through the planner's `Context`. A view, as it expands, reserves the next indexes for its markers and renumbers them. A saved query it uses is expanded during its expansion, so reserves later indexes, and is never renumbered twice. The parameters are asked for with the query's own: the query's first, then the saved queries', outer before inner, and a name used in both is one parameter, as in Access.

Dropped: result exports, and compiled-result caching (2026-12-05, see *Compilation pipeline*). Deferred until there are other users: sharing, table and column permissions, per-user rate limits (2026-12-05), and the security review. The review was done on 2026-12-13 ([security-review.md](archive/security-review.md)); what it found that a signed-in user could exploit has been fixed, and its open items must be settled before other users. Catalog caching is not needed: with lazy loading N5 holds on 1,000 tables (2026-12-05, see *Catalog*). The security review was phase 3's gate; deferring it was a decision (2026-11-29), recorded on the diagram as a gate deferred rather than passed, and it must pass before Query Studio is offered to other users.

**Definition of done (2026-11-29).** Query Studio is complete when a user can open the designer page and, against SQLite and PostgreSQL, pick a connection; add tables, views and saved queries; join them; fill the grid with criteria, totals, sort and parameters; switch to SQL view and back; save and reopen a query with its layout, versions and drift shown; preview it; and copy or export the complete SQL. Each of these is a behaviour in the UI concept specification's checklist with an automated end-to-end test in a real browser, and adding PostgreSQL changes nothing in the core. That is phase 5's gate. (The last condition did not hold; on 2026-12-06 the gate was passed by decision, with the changes recorded as findings. See phase 5.) Extended 2026-12-12: done also needs phase 6's items, the Access designer's behaviours the specification plans.

**Phase 4 status (2026-11-29): designer page built, checklist C, V, G, S, R and Q passing end to end, 346 tests green.** The page is one HTML file, `qs-ui/src/main/resources/META-INF/resources/index.html`, served by Quarkus: the prototype's layout and styles, with a new script (no framework, no build step) that edits a design and shows what the API answers. Every SQL string, diagnostic and type comes from the server. The end-to-end tests drive Chromium through Playwright for Java 1.65 from the Maven build (`qs-server/src/test/java/…/ui`), signing in on the test identity provider's login page as a user would; each test has a fresh browser context.

Three findings from building it:

- **The output SQL is written from Calcite's plan, not from the design.** `RelToSqlConverter` writes Unique Values over grouped fields as `GROUP BY`, expands `*` and Output All Fields into field lists, names a second copy of a table itself (`"Customers0"`, not `Customers_1`), and writes a saved-query source out in full. The SQL is equivalent and it stands alone, which is what the receiving system needs; the designer's own names live in the canonical SQL that is saved.
- **The SQL tab shows the output; editing it edits the canonical SQL.** Clicking the SQL opens the editor on the standard SQL the design is saved as, because that is what `sql:parse` reads and what round-trips; the target SQL may contain dialect forms it does not read. This replaces the specification's *Sent to database* toggle.
- **A saved query whose fields have changed must still open.** `sql:parse` validated first and returned nothing on failure, so a drifted query could not be shown; it now returns the design with the diagnostics.

Built since, test-first, each with a checklist item (2026-12-07): selecting a card's fields by double-clicking its header and dragging the selection onto the grid (V14; double-clicking a header used to add every field at once), dragging grid columns by the header (G17), the Zoom box on Shift+F2 (G18), and F6 between the panes (K1). Each runs on SQLite and PostgreSQL; the clean build has 617 tests green. The WCAG 2.1 AA audit was done on 2026-12-13 ([accessibility-audit.md](archive/accessibility-audit.md)); it added checklist items K6–K11.

**Page modules (2026-12-20).** `index.html` loads `js/main.js` and `unify.html` loads `unify/js/main.js`. Each entry loads the same bootstrap module once. It mounts one session, a workspace, injected adapters and presentation components. The pages retain their own markup and styles. The native ES modules are served as they are. Since step 2 of the implementation plan, Maven also builds a Vite bundle with the React File menu and the typed API client.

| Module | Holds | Tested by |
| --- | --- | --- |
| `editor/transition.js`, `editor/design.js` | The query model: every edit the designer makes (columns, Field cells read as Access reads them, totals, criteria rows, sources, joins, card places, field selection) and the design to and from the API | Unit tests |
| `presenters/view.js`, `application/projections/` | The markup for each part of the page, from the data it shows | Unit tests |
| `adapters/http.js` | One function per API endpoint, over a `fetch` passed in | Unit tests with a fake `fetch` |
| `contracts/text.js`, `contracts/markup.js` | Escaping, type badges, SQL colouring, drift messages | Unit tests |
| `projects/v1.js`, `projects/layout.js`, `application/documents.js`, `adapters/files.js` | Project format, snapshots, restore and file operations | Unit tests and File menu workflows |
| `tour/`, `application/suspension.js` | Walkthrough registry, controls and tour execution | Checklist assignments and browser walkthroughs |
| `application/workspace.js`, `application/session.js` | Visit and editor ownership, pending actions and frozen snapshots | Deterministic Node tests with controlled clocks and responses |
| `ui/` | Presentation, event binding, drag geometry, dialogs and focus | [Shared browser cases](../qs-api/src/test/java/dev/mars/querystudio/api/browser) executed separately on each page |

The tests in `qs-ui/src/test/js` use Node's built-in test runner on Node 22 or later. Maven installs the locked test dependencies with npm and skips them with `-DskipTests`. Acorn parses the JavaScript modules and eslint-scope distinguishes global references from local bindings. The [browser rules](../qs-ui/src/test/js/architecture.mjs) and [compiled Java rules](../qs-server/src/test/java/dev/mars/querystudio/server/ServerArchitectureTest.java) enforce dependency direction. The latter use the JDK's `jdeps` tool.

The [full browser check](../README.md#building-and-testing) records Chromium coverage before reloads, page changes, context replacement and at the end of each test. Browser errors fail the test. Each run uses a new directory and a fingerprint of the web sources. The reporter validates the current fingerprint, checks each JUnit discovery row against the browser entry that executed, and combines Chromium and Node hits by relative path. It requires 100% line and within-line coverage of the production JavaScript files. Coverage complements the assertions on user-visible results.

**Phase 4 gate passed (2026-12-05).** Every behaviour in the UI checklist, all 53 from C1 to Q7 with V13 and G16 added since, has a browser test, and all pass end to end in Chromium in a clean build (399 tests green). The features above that are not built are outside the checklist; each goes into it with a browser test first. Phase 5 is current. The diagram is drawn from `docs/images/delivery-plan.html` (screenshot of its `#plan` element).

**Phase 5 status (2026-12-05): PostgreSQL added; the shared suite and the whole UI checklist pass on SQLite and on PostgreSQL; the core had to change.** Built test-first: Northstar on PostgreSQL in the test kit (`NorthstarPostgres`, one container per JVM, a database per call); learning tests for Calcite's PostgreSQL dialect and pgjdbc; the PostgreSQL bundle in `engine.dialects` (see *Database dialects*); the shared suite (`SharedSuiteTest`, 56 tests); a PostgreSQL connection in the server tests (`PostgresqlApiTest`); and the checklist under the `OnPostgresql` profile, 113 browser tests in all with C7 added. N5 holds on PostgreSQL: median 130 ms against 27 ms on SQLite.

The gate asks for no changes to the core, and that did not hold. The core was written for a database without schemas, and named tables by their bare name. These changed, each test-first, each a finding:

1. `engine.catalog`: a schema becomes a Calcite sub-schema; a table knows its qualified name; foreign keys name their tables with their schemas; column reads match names exactly (the `_` wildcard above, which SQLite had too).
2. `engine.design`: `Canvas.addSource` takes a qualified name, finds the table by its path and matches foreign keys on the whole name.
3. `qs-server`: the catalog API gives `qualifiedName` and a qualified `referencedTable`; `design:add-source` takes `table` as a qualified name (a contract change; the bare string is no longer accepted).
4. The page: tables are known by qualified name; the list and the Add Tables pane show the schema before the name.

Unchanged for PostgreSQL: the compiler, design-to-SQL and SQL-to-design mapping (qualified names already round-trip), execution, saved queries, drift and runs. **Phase 5 gate passed (2026-12-06), by decision.** The owner counted the gate as passed with the changes above recorded as findings: the condition "no changes to the core" turned out to mean no changes to compilation, and the schema support is general, not PostgreSQL's. All six phases were then done; phase 6 was added on 2026-12-12.

*Known limits found in phase 5:*

- A PostgreSQL schema named `queries` collided with the saved-query schema (`SavedQuerySchema.NAME`): its tables were listed, and adding one was read as a saved query. Fixed 2026-12-06: such a schema is not listed, its tables cannot be added, and the catalog API's `notices` and the sidebar say why (C8). The saved-query schema was not renamed: no name is free in every database, and renaming would change every saved query's SQL.
- Each lazy catalog read opened its own connection, and a compile took about 130 ms on PostgreSQL against 27 ms on SQLite. Measured (2026-12-06): opening a PostgreSQL connection takes about 10 ms and a compile opened three; a compile with a new connection per read took 82 ms, with all reads on one fresh connection 40 ms, and with the catalog already read 4 ms. Fixed with a pool per target (see *Execution*): the median is now 34 ms on PostgreSQL, 25 ms on SQLite and 25 ms on the 1,000-table catalog. The gain is larger than opening connections alone explains; the driver's per-connection caches staying warm is the likely rest, not measured.
- The catalog lists tables and views only, not materialized views, partitioned tables or foreign tables.
- Column types without a Calcite equivalent (uuid, json, arrays, bit strings) are ANY: they can be selected and shown but not compared or joined.

**Phase 6 (planned and done 2026-12-12): Access designer fidelity.** The core requirement is to copy the Access query designer (restated 2026-12-12). Comparing the UI concept specification with Access found 27 behaviours to build: checklist items V22–V29, G22–G37, K5, R13 and R14 under *Planned* (G37 was added by step 1). Two built behaviours also change: V12 (the Shift-click join) is removed, and R3 (all parameters in one dialog) becomes R13 (one at a time). Sources are in the Access reference.

*How each item is built.* The rules above apply unchanged:

1. The item's browser test is written first and fails, on SQLite and on PostgreSQL.
2. Unit tests in `src/test/js` drive the page modules.
3. Items that change SQL also start with Java tests in the design or compiler package of `qs-engine`, golden SQL in the shared suite, and the round-trip property (`DesignRoundTripProperties`) extended to generate the new design element.
4. When the item passes, it moves from *Planned* into its class's list in the checklist.
5. `npm run browser-coverage` stays at 100%.

*Step 1: decisions and spikes* (done 2026-12-12). Five planned items depended on questions in *Decisions needed and risks*. Each was answered with throwaway spike code, and the learning tests were kept, as in phase 1. The results are in [spike results](archive/spike-results.md), and each question is now a decision:

| Question | Spike | Blocks |
| --- | --- | --- |
| Top Values as a percentage | The SQL for "the first *n*% of rows in sort order" through `RelBuilder` and `RelToSqlConverter` on SQLite and PostgreSQL. A likely form is `ROW_NUMBER()` against `COUNT(*) OVER ()` in a subquery. Then the rounding rule, and how SQL view recognises the form so that it round-trips | G30 |
| Crosstab SQL | One conditional aggregate per heading through Calcite. Whether a crosstab without Column Headings writes in the headings found at design time or is refused. How the saved SQL reopens as a crosstab rather than a totals query | G35 |
| Unique Records | The semi-join (`EXISTS`) that returns each row of the one source once, and how SQL view recognises it | G36 |
| A parameter alone in a Field cell | A learning test: how Calcite's validator types `SELECT :p` with no typing use. Then the cast that makes it text unless declared | R14 |
| Expression Builder's functions | Where the list of standard SQL functions a database supports comes from: Calcite's operator table, narrowed by each dialect bundle's `DialectSupport`. Then the shape of the API that serves it | G27 |

Column properties (G31) needed a decision but no spike: they are saved in the layout map with the card places, since the saved-query API keeps the layout as it is sent, and Format offers Access's named formats first.

Step 1 found two more things. The Parameters dialog cannot declare a type, which Access's can and R14 needs, so G37 was added. And Query Studio's SQLite dialect writes VARCHAR casts with a character set SQLite rejects, and EXTRACT, which SQLite lacks, so COALESCE on text, CAST and EXTRACT in a cell fail when the query runs.

*Step 1b: the SQLite bug* (done 2026-12-12). Before the features, the bug was fixed test-first. The shared suite's `functions-in-cells` case ran COALESCE on text, a CAST to VARCHAR and EXTRACT through the production compiler on both databases, and failed on SQLite. The SQLite dialect now writes text casts as `TEXT` and EXTRACT with `strftime`.

*Step 2: page-only items.* No API change, in this order:

1. V27 (Ctrl- and Shift-click field selection), which removes V12 and its test. *Done 2026-12-12.*
2. V28, V26, and V25 (card sizes, kept in the layout). *Done 2026-12-12.*
3. G25, G24, G29, and G28 (grid column widths, kept in the layout). *Done 2026-12-12.*
4. G26, K5, G32 and G34. *Done 2026-12-12.*
5. G23 (the Field and Table drop-downs), then V29 (Join Properties' *New…*). *Done 2026-12-12.*
6. R13 (prompts one at a time). The run API already takes an explicit null, so an empty prompt is sent as null. *Done 2026-12-12.*
7. The shortcut menus last, because they reuse every command above: one menu for the whole page (right-click, Shift+F10 and the Menu key, arrow keys, Enter, Esc), then V22, V23 and G22. *Done 2026-12-12; step 2 is complete.*

*Step 3: items that change the server or the SQL.* Each needs its step 1 decision first:

1. G33, the *Options* dialog. *Show Table Names* and *Output All Fields* are the page's own. *Enable AutoJoin* adds an `autoJoin` flag to `design:add-source`, and `Canvas.addSource` honours it. *Done 2026-12-12.*
2. V24, renaming a source. `engine.design` renames the alias in the canonical `SqlSelect`, including every identifier that names it in the grid's cells, so the cells are rewritten from the parse rather than as text. A duplicate or invalid alias is refused. *Done 2026-12-12:* `Canvas.renameSource` and `CellSql.renameSource`, behind `design:rename-source`.
3. G37 (declared parameter types, applied as casts by the compiler) and R14 (*done 2026-12-12:* `QueryCompiler.withParameterTypes`, and a lone select-list parameter cast to VARCHAR), then G27 (the functions API and the Builder dialog; *done 2026-12-12:* `Functions` in `engine.dialects`, `FunctionsTest` runs every offered function on both databases, `GET …/functions`).
4. G31, column properties, applied by the results preview. *Done 2026-12-12:* Access's named formats in `text.js`, the properties in the layout's `columnProps`.
5. G30 (*done 2026-12-12:* `DesignView.topPercent`, the `QUALIFY` written by `DesignToSql` and read back exactly by `SqlToDesign`, the shared suite's `top-values-percent`, and percentages in the round-trip property), G36 (*done 2026-12-12:* `DesignView.uniqueRecords`, the `EXISTS` written by `DesignToSql` and read back by `SqlToDesign`, the shared suite's `unique-records`, Unique Records in the round-trip property with a coverage check, and the compiler's parameters, bound values and field references inside a subquery), and G35 last, because crosstab is the largest item. It adds a Crosstab row to the design, the SQL decided in step 1, SQL view's recognition of it, and its result columns. *Done 2026-12-12:* `GridColumn.crosstab` and `DesignView.crosstab` and `columnHeadings`; `DesignToSql` writes the conditional aggregates and says what a crosstab lacks; `SqlToDesign` reads them back, leaving other conditional aggregates as expressions; `ColumnHeadings` and `design:column-headings` read the headings from the data; the shared suite's `crosstab`, checked against `FILTER`; crosstabs in the round-trip property with a coverage check.

*Step 4: closing the gaps in the Access reference.* Some items rest on Access behaviour that no source read on 2026-12-12 confirms:

- Ctrl+F2 for the Builder.
- The contents of the shortcut menus on cards, fields, the canvas and the grid.
- Whether the Table row limits the Field drop-down.
- The Return box's list of values.

Each is checked in a copy of Access before its item closes, and the reference is updated. If no copy of Access is available, the item keeps the specification's behaviour, and the reference says it is unverified.

*Done 2026-12-12.* Access is installed on the development machine, and its shortcut menus were read from it through its COM object model. The join line and grid menus were as built. Following Access, the card's header gained *Size to Fit*, and the canvas menu became *SQL View*, *Datasheet View*, *Add table…*, *Parameters…*, *Properties*, in Access's order (V23). Ctrl+F2, the Return box's list and whether the Table row limits the Field drop-down could not be read that way: they keep the specification's behaviour and the reference says they are unverified.

*Gate.* The gate has three parts:

- Every *Planned* item, G37 included, is in the checklist with a browser test passing on SQLite and PostgreSQL, and V12 and R3 are gone.
- The round-trip property covers renamed sources, Top Values percentages, Unique Records and crosstabs, and the shared suite has golden SQL for each.
- Page coverage is still 100%.

The definition of done gains phase 6's items. The diagram shows phase 6 as current.

**Phase 6 gate passed (2026-12-12).** Every item planned on 2026-12-12 is in the checklist with a browser test, and the 246 browser tests pass on SQLite and, for the connecting and grid classes, PostgreSQL, where every phase 6 grid item runs. V12 is gone, and R3 no longer prompts for all parameters in one dialog. The round-trip property generates renamed sources, Top Values percentages, Unique Records and crosstabs, with coverage checks for the last two, and the shared suite has golden SQL for functions in cells, Top Values as a percentage, Unique Records and a crosstab. Page coverage is 100% of lines and code, and the full build passes (943 tests). The gate found that the build had not run the round-trip property, whose class name surefire does not pick up by default; `qs-engine` now includes `*Properties` classes, so its 300 generated designs are checked in every build. All seven phases are done.

**Layout made Access's (2026-12-13).** A review of the screen against the books' screenshots of Access's query designer found that the prototype's stacked page had been kept where Access has one window. The UI concept specification now takes Access's layout: a ribbon with the *Query Design* tab's groups, the Navigation Pane, one query window whose Design, SQL and Datasheet views replace one another, docked Add Tables and Property Sheet panes, and a status bar with the view buttons. It is built test-first as checklist items L3–L8, with no change to compilation; the one server change is that adding a source reports what each foreign-key field references, so join lines show Access's *1* and *∞*. The page's scripts stay at 100% coverage.
