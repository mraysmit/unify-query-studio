# Query Studio qualification runbook

## Development waiver and pilot decisions

**3 January 2027 · Mark Raysmith, project owner.** The owner approved completing local development before staging is available. This waives the [P0 sequencing requirement](../IMPLEMENTATION_PLAN.md#p0--establish-the-baseline) for the outstanding environment inventory and external acceptance work. Staging access, real owners and grants, human accessibility checks, recovery and pilot evidence depend on the deployment environment and its users. They remain required before release. This decision does not authorise a deployment, production data changes or pilot access.

Mark Raysmith owns the outstanding P0 decisions and this waiver. The following are approved requirements. Use the [implementation record](../IMPLEMENTATION_RECORD.md) to distinguish implemented features from planned work.

| Decision | Approved scope |
| --- | --- |
| Execution | Query Studio designs, validates and previews queries. Unify performs operational execution. |
| Access | Saved queries are private for the initial release. Sharing and granular permissions are deferred. |
| Personal databases | Only explicitly authorised users may register private connections and upload temporary SQLite copies. |
| Concurrency | Administrators can override limits per connection. Local private SQLite has no shared query limit. Local private PostgreSQL defaults to four concurrent queries per user. Remote shared PostgreSQL defaults to two per user with a configurable aggregate limit per database. |
| Retention | Keep unsaved workspaces for 24 hours, saved queries and versions until explicitly deleted, and audit records for 90 days. Remove temporary SQLite uploads on disconnect or expiry. |
| Recovery | Recovery time objective of four hours and recovery point objective of one hour. Operational limits are configurable. |
| Accessibility | Chrome and Edge on Windows, NVDA, Windows contrast themes, keyboard-only operation and browser zoom through 200%. |

## Evidence required before release

Mark Raysmith coordinates the following items. Assign deployment operators and reviewers before the relevant rehearsal.

| Responsible team | Evidence still needed |
| --- | --- |
| Product and Unify integration | Verify the SQL handoff example, identify pilot users and decide the future behaviour of the root URL. |
| Product and accessibility | Record the tested versions and approve screen comparisons and manual results. |
| Identity and data owners | Supply the staging reference, issuer, audience, role mapping, target grants, existing owner mappings, uploads inventory and staging data scope. |
| Operations and DBA | Identify the secrets provider, packaging host, network boundaries, instance count, expected load, target sizes and aggregate database limits. Verify capacity, retention and recovery. |
| Release and on-call teams | Identify the release and rollback operators, alert destinations, thresholds, last compatible artifact and recovery evidence. |

Record each decision with a date, accountable person and restricted evidence location. Keep credentials, tokens, owner lists, private filenames and database contents out of this repository. A waiver must identify the specific item, owner and reason.

## Repeat the local checks

Use the [build prerequisites](../../README.md#building-and-testing) and an isolated checkout. Run the full regression and browser matrix separately from these opt-in checks. The integration tests create disposable databases and test identities.

```sh
mvn -pl qs-api -am test "-Dtest=DesignerBaselineIT,DesignerZoomIT,RecoveryRehearsalIT,ReadinessFixtureIT" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dquarkus.http.test-port=0"
```

Verify that Surefire ran all four named classes. The reactor flag permits modules without a matching class. Review images and focus metadata under `test-reports/p0` and `test-reports/qualification`. The two narrower sizes in the baseline use 125% and 200% tab zoom on a 1280 × 720 viewport. The extra checks use a disposable browser profile. Forced-colour emulation cannot verify the Windows theme or what a screen reader says.

## Staging checks

1. Record the revision, artifact checksum, environment and operator. Resolve the [configuration example](application.properties.example) outside source control. Confirm that HTTPS is active, developer sign-in and database cleaning are disabled, personal connections have no unintended grants, and target accounts have read-only access. Verify audit retention separately from the workspace timeout.
2. Verify a fresh sign-in on `/unify.html` against the designated issuer. Check that the expected roles match the configured grants. Repeat with a restricted user. Check an expired session and a denied target without recording tokens or query results.
3. Run the [deployment checks](../../qs-api/src/test/java/dev/mars/querystudio/api/DeploymentReadinessIT.java) from a trusted build host against the approved origin. Set `QS_CHECK_ORIGIN` to the HTTPS origin without a path. Set `QS_CHECK_TOKEN_FILE` to a restricted file outside the checkout containing a short-lived, least-privileged bearer token. The token must be issued for Query Studio. Use a separate run for each optional target, setting `QS_CHECK_TARGET` to its configured ID. Run only the required check when no target is approved.

```sh
mvn -pl qs-api -am test "-Dtest=DeploymentReadinessIT#requiredServices" "-Dsurefire.failIfNoSpecifiedTests=false"
mvn -pl qs-api -am test "-Dtest=DeploymentReadinessIT#optionalTarget" "-Dsurefire.failIfNoSpecifiedTests=false"
```

Confirm one test ran in `qs-api` for each command. The required check reads the authenticated library revision from PostgreSQL. It does not establish that the provider can issue fresh tokens. The optional check reads one authorized catalog. A 401 requires checking the token and issuer. A 404 may indicate a missing grant or an unknown target. Check the role configuration before investigating target connectivity. A failed optional check alone does not establish an application outage. Rotate or retire the check token after use.

4. At 1440 × 900 and 1280 × 720, record browser, input method, zoom, active control, announcement and any lost text. Repeat with 125% and 200% zoom. Check relevant forms at 320 CSS pixels. Follow the [accessibility audit](../archive/accessibility-audit.md#still-to-check-by-hand) using an agreed screen reader, Windows contrast themes and text spacing. Check keyboard joins, invalid criteria and correction, a failed switch, retry and conflict dismissal. Use the actual Windows file chooser and a staging PostgreSQL login.
5. Compare the Seattle journey, latency and error rates with the agreed targets under realistic load. Test controlled service, target and storage failures. Confirm who receives each alert and record the actual operator action. Check temporary file recovery and cancellation after restarting the single instance. Leave replication disabled until cross-instance recovery is proven.

## Restore and rollback

1. The DBA keeps an untouched backup and restores a separate, access-restricted copy. Record the backup time and last committed change. Run [owner-inventory.sql](owner-inventory.sql) on the copy before migration. Investigate any broken histories and reconcile counts against the source under the same snapshot. The query covers saved libraries. Inventory active workspaces and personal uploads separately.
2. On a second copy, apply the reviewed migrations. Link only identities verified by the identity owner. Reconcile counts, version contents and unresolved owners against the first copy. Check account isolation and historical audit attribution. Stop on discrepancies.
3. Rehearse the previous compatible build on another restored copy. If it cannot read the migrated schema, stop writes and rehearse a forward repair or a controlled restore with post-backup changes reconciled. Record elapsed time, unrecovered changes and the operator decision against the agreed objectives.
4. Apply the [rollout stop conditions](../IMPLEMENTATION_PLAN.md#p5--pilot-and-rollout-decision) before any pilot expansion. A disposable V7 restore supplies local migration evidence only.
