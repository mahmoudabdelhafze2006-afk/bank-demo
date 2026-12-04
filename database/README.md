# Database

MySQL 8 is the database this project is built for. `bank_system` has six tables:
`users`, `accounts`, `transactions`, `audit_log`, `fraud_flags`, `daily_reports`.

```
database/
├── mysql/
│   ├── bank_system_sample.sql   # full schema + sample rows (the file shipped with the course)
│   ├── demo-passwords.sql       # sets the classroom password Demo@1234 on the 5 sample users
│   └── migrations/
│       ├── 001_add_ledger_integrity_constraints.sql          # OPTIONAL, additive
│       └── 001_add_ledger_integrity_constraints_rollback.sql
└── h2/
    ├── bank_system_h2_schema.sql   # schema only, idempotent, applied on every start
    └── bank_system_h2_seed.sql     # sample rows, applied ONCE on a new database
```

## MySQL: first-time setup (Windows)

```bat
mysql -u root -p < database\mysql\bank_system_sample.sql
mysql -u root -p < database\mysql\demo-passwords.sql
```

`bank_system_sample.sql` begins with `DROP TABLE IF EXISTS` — it is a **fresh-install** script.
Never run it on a database whose data you want to keep.

Check what you have:

```sql
USE bank_system;
SELECT account_number, balance FROM accounts ORDER BY id;
SELECT COUNT(*) FROM transactions;
```

Expected after a fresh import: 3 accounts (5000.00 / 3000.00 / 10000.00), 5 transactions.

## Configuring the application

The backend reads three environment variables (see `../.env.example`):

```
DB_URL=jdbc:mysql://localhost:3306/bank_system?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC
DB_USERNAME=root
DB_PASSWORD=your-password
```

`spring.jpa.hibernate.ddl-auto=validate` is on: Hibernate checks the schema and **refuses to start**
if a table or column does not match the entities. That is deliberate — it prevents the application
from silently writing to a database that is not the one you think it is. The startup log prints the
exact JDBC URL (`[db-check] connected to: ...`).

## Migrations

Migration `001` is **optional**. The application already enforces everything it contains; the
migration repeats it for direct SQL clients as CHECK constraints and triggers. It adds no column and
changes no data, and it is reversible:

```bash
mysql -u root -p bank_system < database/mysql/migrations/001_add_ledger_integrity_constraints.sql
mysql -u root -p bank_system < database/mysql/migrations/001_add_ledger_integrity_constraints_rollback.sql
```

> Its triggers block `DELETE` on `transactions`/`audit_log`. Roll it back before reloading the
> sample dump, otherwise the import of the fresh-install script will be refused.

## Backups (do this before any manual SQL)

```bash
mysqldump -u root -p --databases bank_system > bank_system_backup_$(date +%F).sql
mysql     -u root -p bank_system < bank_system_backup_2026-12-04.sql     # restore
```

## H2 fallback (no MySQL installation)

Used by `./run.sh --h2`, `windows\run.bat` and the Docker image.

* `bank_system_h2_schema.sql` runs on every start and only contains `CREATE ... IF NOT EXISTS`,
  so it can never modify existing rows or balances.
* `bank_system_h2_seed.sql` is applied **once**, by `tests/db/create-h2-db.sh` (CI, `run.sh`) or
  `docker-entrypoint.sh`, and only when the database file does not exist.

The old configuration ran the sample `MERGE` statements on every boot, which reset all balances to
the sample values on each restart. That was one of the causes of the reported
"transfer disappears after login" bug.
