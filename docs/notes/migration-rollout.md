# Database migration rollout

## Changes

V6.1 adds missing orders.transferred_at, computer_id and account_id, foreign keys, and nullable session_id before existing V7/V9 execute. V10 reconciles databases that already passed V9 and backfills missing links. Both scripts inspect schema metadata before adding columns/foreign keys. Previously applied migration files are unchanged.

## Fresh installation

Use an empty disposable MySQL 8.0 schema with the normal migration locations and `spring.jpa.hibernate.ddl-auto=validate`. Flyway must reach V16 before application use. Verify session-linked and sessionless orders. Repeat startup and confirm no pending migrations.

## Existing installation

1. Back up schema, data and flyway_schema_history; restore to a disposable schema first.
2. Inspect applied versions, checksums, existing columns, foreign keys and orphaned references. Resolve unexpected drift rather than automatically repairing history.
3. Set `SPRING_JPA_HIBERNATE_DDL_AUTO=validate`. If V6.1 is pending below the installed version, set `SPRING_FLYWAY_OUT_OF_ORDER=true` for this upgrade so V6.1 runs before the later pending migrations.
4. Verify preserved row counts, nullability, FK integrity and backfilled links; exercise both ordering modes.
5. Remove the out-of-order override and restart with validation. Repeat the verified procedure for the real deployment after backup.

A missing historical zone catalog entry must be reconciled before assigning that zone to a machine. Inactive historical zones can remain assigned.

## Recovery and evidence

MySQL DDL can leave partial schema changes. Before retrying a failed migration, inspect the schema and Flyway history. V6.1 and V10 have metadata guards. V12 runs two separate CREATE INDEX statements, so check which indexes exist before retrying. Repair only the failed history entry after checking the cause. Restore the verified backup for rollback.

Fresh-install and synthetic-upgrade checks passed in the backend suite. A restored copy of the configured local V9 cafe database also passed migration to V11.1, row-count/snapshot/link checks, repeat Flyway validation and Hibernate startup. See `docs/notes/migration-rehearsal.md` for evidence and limits. The live database has not been upgraded.

## Billing snapshot rollout (V11 / V11.1)

Flyway now runs before Hibernate validation. V11 adds immutable billing snapshots; V11.1 backfills legacy package benefits. Java migration classes under src/main/java/db/migration must be included in the packaged application. Review active-session tariffs and pending package names before upgrading: past edits cannot be reconstructed automatically. Back up first. New snapshots reflect the legacy values available at migration time.

The ownership/billing test suite now includes disposable local MariaDB databases accessed via JDBC, covering clean installation and V10-to-V11.1 upgrade with historical records, validation, repeat startup and concurrent billing requests. This supersedes the earlier statement that no disposable database testing was possible. The subsequent local cafe database copy rehearsal is recorded in `docs/notes/migration-rehearsal.md`.

## Revenue report indexes (V12)

V12 adds `(status, confirmed_at)` indexes to `orders` and `time_purchases`. It applies in normal order from V11.1. The application writes timestamps in Vietnam wall time after startup. V12 leaves historical timestamp values as stored, so review any periods previously written by a JVM running in another time zone before relying on daily totals.

## Role-change sign-out (V13)

V13 assigns an authentication generation to existing accounts and adds a nullable generation to refresh tokens. Access and refresh tokens issued before V13 lack the binding and require a one-time sign-in after deployment. Deploy the backend and frontend together so the frontend can show the dedicated role-change message. Test a role change and a name-only edit on a restored test database before rollout.

If V13 is interrupted, inspect both `auth_generation` columns and check that every existing account has a generation before retrying.

## POS recovery, unused playtime and usage intervals (V14–V16)

- V14 adds nullable request identity and receipt fields. Old receipts remain readable. New POS clients send an operation key so reconnecting after payment uses the existing purchase.
- V15 adds remainder columns with zero defaults. The application carries purchased value that did not buy a whole machine minute into the next credit, or back into the account when closing a session. Previously rounded historical credit is unavailable at upgrade.
- V16 adds the current interval start and an archive of completed machine intervals. Sessions already transferred before this migration retain historical attribution to the last recorded machine up to the next tracked transfer. New transfers keep the original opening machine and order delivery location. Reports cap the current interval at expiry.

Before rollout, dump both database data and Flyway history, back up the upload volume, and restore the dump onto an isolated MySQL 8.0 instance. Compare counts and totals for confirmed orders, confirmed purchases and account balances before starting the app. Run the migration, restart with Hibernate validation and out-of-order disabled, and repeat the comparison. During the app smoke, verify a cash top-up replay, expired-session closure, a transfer across machines, and access to an existing uploaded image. Use the verified pre-upgrade database and upload backup to rehearse rollback.

Use test credentials and a test merchant when checking the QR workflow. For the first live shift, reconcile cash and bank transfers against confirmed purchases and orders, then compare credited minutes and sample machine intervals. Record device, OS and browser during physical-phone acceptance.
