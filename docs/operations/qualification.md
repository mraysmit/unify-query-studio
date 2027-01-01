# Query Studio qualification runbook

The [plan](../IMPLEMENTATION_PLAN.md#p0--establish-the-baseline) requires a completed baseline or a named waiver before step 4. Use this checklist with the [workflow inventory](workflows.md) and [local results](../IMPLEMENTATION_RECORD.md). No waiver or release approval has been recorded.

## Open decisions

| Responsible team | Evidence still needed | Named owner |
| --- | --- | --- |
| Product and Unify integration | Confirm SQL handoff, example and supported scope, pilot users, need for sharing and finer access controls, and future behaviour of the root URL. | Unassigned |
| Product and accessibility | Record supported OS, browser and assistive technology versions and approve screen comparisons. | Unassigned |
| Identity and data owners | Supply the staging reference, issuer, intended audience, role mapping, target grants, existing owner mappings, temporary upload policy and staging data scope. | Unassigned |
| Operations and DBA | Identify the secrets provider, packaging host, network boundaries, instance count, expected load, target sizes, limits, audit retention, recovery time and allowable data loss. | Unassigned |
| Release and on-call teams | Identify the release and rollback owners, alert destinations, thresholds, last compatible artifact and recovery evidence. | Unassigned |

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
