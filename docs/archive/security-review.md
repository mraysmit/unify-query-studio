# Security review, 2026-12-13

> **Archived on 20 December 2026.** Open findings remain tracked in [P2 of the production plan](../production-implementation-plan.md#p2--qualify-multi-user-access).

Phase 3's deferred gate: a review of `qs-server` (its endpoints, configuration and page) and of the code that decides what SQL reaches a database (`qs-compiler`, `qs-execution`, `qs-dialects`). It was done by reading the code; nothing was attacked in a running deployment. Each finding below says whether it has been fixed, and how it was confirmed.

**Summary.** Nothing found can be exploited by a signed-in user today to reach another user's data or to change a database. Two items of sign-in configuration and the lack of per-user limits must be settled before other users are let in. One stored XSS, harmless while queries are private but serious once they are shared, has been fixed.

## Fixed

| Finding | What was wrong | Fix | Test |
| --- | --- | --- | --- |
| Stored XSS through a saved query's layout | `placeCards` copied a saved layout onto each source as it was, and a card's place and size went into its `style` attribute unescaped. A layout saved through the API could put markup in the page of whoever opens the query: today only its owner, but anyone once sharing exists. It could also overwrite a source's alias or fields | Only finite numbers are taken for a card's place and size and a column's width | `design.test.js`: "placeCards takes only numbers from a saved layout" |
| No security headers | No Content Security Policy, framing or sniffing headers | Every response has `Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`. The page has no inline script, so scripts load only from its own origin. Every browser test runs under this policy | `SecurityHeadersTest` |
| No request size limit | Only Quarkus's default of 10 MB | `quarkus.http.limits.max-body-size=256K` | `SecurityHeadersTest` |
| SQL without FROM answered 500 | `SELECT 1` sent to `sql:parse` failed with a NullPointerException | Left to SQL view with a reason; since 2026-12-17 shown in Design view as a grid with no field lists (`SELECT *` without FROM stays in SQL view) | `SqlToDesignTest` |
| A cancel before a run starts was lost | A driver's cancel stops only a running statement, so a cancel between start and execution was ignored and the query ran in full | A cancelled handle does not execute | `QueryRunnerTest` |
| Column headings audit gaps | Reading a crosstab's headings was recorded as a run, a refusal was not recorded, and a database that could not be reached escaped unrecorded | Recorded as `COLUMN_HEADINGS`, with the outcomes a run has: DENIED, OK, FAILED, TIMEOUT and UNREACHABLE | `AuditLogTest` covers DENIED and OK; the other three have no test |

## Open: to settle before other users

1. **Bearer tokens are not checked for their audience** (`application.properties`). A token the identity provider issued for another application in the same realm would be accepted. Set `quarkus.oidc.token.audience` to this server's client ID, and add a test that a token for another client gets 401. The client ID depends on the deployment.
2. **A user is identified by a name that can change.** Saved queries, run cancellation and the audit log use the principal name, which with Keycloak is the user name unless `quarkus.oidc.token.principal-claim` says otherwise. A renamed or reused user name would take over another user's saved queries. Set the principal claim to `sub` on both tenants. Queries saved under the old names would then need their owner rewritten, so this is cheapest before there are users.
3. **One user can starve the others** (`TargetDatabases`, `Catalogs`, `RunsResource`, `DesignResource`). Each connection has one pool of 8 database connections for everyone, and there is no limit on one user's concurrent runs, nor any rate limit. Compiles, parses and table additions read the catalog on the same pool. Eight 30-second runs from one user block everyone on that connection for 30 seconds. Wanted: a per-user limit on concurrent runs and column-heading reads, per-user rate limits (already deferred), limits on the size of a design (columns, criteria rows, SQL length), and a separate small pool for catalog reads.
4. **The database's own error text is shown to the user** (`RunsResource`, `DesignResource`). It helps a user fix their SQL, as Access shows the database's message. But a PostgreSQL message can name objects outside the user's catalog or quote data values. Decide whether to keep it or map SQL states to fixed messages and log the full text.
5. **Read-only rests on the driver and the parser.** The connections are opened read-only (PostgreSQL `readOnly=true, readOnlyMode=always`; SQLite `open_mode=1`), and the compiler accepts one query that uses only standard SQL functions, so `pg_sleep`, `dblink`, `set_config`, `pg_read_file`, `PRAGMA` and `ATTACH` cannot get through. A second line of defence belongs in the database: a role that may only SELECT, with `default_transaction_read_only=on`, and a server-side `statement_timeout`. The review suspects, but did not confirm, that a JDBC URL with `readOnly=false` in it would override the driver setting; such URLs should be refused at start-up.
6. **CSRF rests on `SameSite=Strict` alone.** A sibling subdomain counts as the same site. Check the `Origin` of cookie-signed POST, PUT and DELETE requests, or require a custom header.
7. **Secrets.** Target-database credentials are part of `qs.connections.*.jdbc-url`; they belong in a secret store or credentials provider. `quarkus.oidc.web.credentials.secret` defaults to empty, so a deployment that forgets it still starts; it should fail at start-up.
8. **Smaller items.** The saved-query list and version history do not recheck that the user may still use the query's connection (opening a query does). The page keeps parameter values in session storage and layout preferences in local storage, which are per browser, not per user. The dev-mode sign-in should refuse requests that do not come from the local machine.

## Checked and sound

- **Sign-in:** the page and every `/api` path need a signed-in user; there are no health, OpenAPI or other endpoints.
- **Connection permission:** every endpoint that takes a connection checks that the user may use it; runs and column-heading reads also check the run permission. A connection the user may not use looks like one that does not exist (404).
- **Saved queries:** every statement filters on the owner and uses bound parameters; a saved query used as a source is limited to its owner and connection. No way was found to read, list, change or see the versions of another user's query.
- **Cancelling a run:** only the user who started it may cancel it.
- **SQL that reaches a database:** one statement, which must be a query; only standard SQL operators and functions; tables only from the catalog, with system schemas hidden; identifiers quoted; criteria values bound as parameters.
- **Bounds:** the row limit and timeout are enforced on the server; at most 200 column headings are read.
- **The page:** every value written into the page as HTML goes through `esc`, apart from the layout fixed above.
- **Audit:** each event is written on its own and a failed write fails the request; criteria and parameter values are not logged, only a hash of the SQL.
