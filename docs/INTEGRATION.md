# Integration proof — Frontend ↔ Backend ↔ Database

This file records **how the three layers are wired and how that was verified**, with the commands
used. Everything below was executed in GitHub Actions against real MySQL 8 and against the H2
fallback (`.github/workflows/build-and-test.yml`).

---

## The chain

```
Browser  frontend/src (index.html + app.js + style.css)
   │   fetch('/api/...')          ← no SQL, no credentials, no money logic in the browser
   ▼
Spring Boot  backend/src/main/java/com/example/bankdemo
   │   @RestController  ->  @Service (LedgerService)  ->  Spring Data JPA
   ▼
MySQL 8  bank_system (6 tables imported from database/mysql/bank_system_sample.sql)
```

* `spring.jpa.hibernate.ddl-auto=validate`: if the schema in the database differs from the entity
  mapping by a column type, **the application refuses to start**. Startup succeeding is itself proof
  that the backend and the database agree (this check also caught a real defect — see below).
* The UI is served by the same Spring Boot process, so there is no CORS gap and no second server.
  For a separately hosted UI, `CORS_ORIGINS` + `SESSION_COOKIE_SAME_SITE=none` are documented in
  `README.md`.
* The browser only ever calls `/api/**`; every balance it displays was read from the database in
  that request.

---

## 1. The database is the one that was imported

```bash
mysql -u root -p < database/mysql/bank_system_sample.sql
mysql -u root -p < database/mysql/demo-passwords.sql
java -jar backend/target/bank-demo-1.0.0.jar
```

The startup log states which database is in use:

```
[db-check] connected to: jdbc:mysql://127.0.0.1:3306/bank_system (MySQL 8.0.x) user=root@localhost
[db-check] rows: users=5 accounts=3 transactions=5
[db-check] current balances: EGP-001-1234567890=5000.00, EGP-002-0987654321=3000.00, EGP-003-5555555555=10000.00
```

The CI job fails unless `jdbc:mysql://127.0.0.1:3306/bank_system` appears in that line.

## 2. Frontend → backend → database, end to end

`tests/ui_e2e.js` drives the real page in headless Chrome: log in, read the balance, deposit,
**log out, log in**, transfer, log out, log in — and asserts the numbers in the DOM after each step.
`tests/persistence_test.py` performs the same operations through the REST API and additionally
re-reads the values.

## 3. The balance on screen is the balance in the table

```sql
SELECT account_number, balance, updated_at FROM bank_system.accounts ORDER BY id;
SELECT id, account_id, type, status, amount, reference_id FROM bank_system.transactions ORDER BY id DESC LIMIT 10;
```

A transfer produces exactly two linked rows; the CI checks the join:

```sql
SELECT count(*) FROM transactions o JOIN transactions i
  ON i.id = o.reference_id AND i.reference_id = o.id
WHERE o.type='TRANSFER_OUT' AND i.type='TRANSFER_IN';
```

## 4. Persistence across a restart

The CI starts the backend, writes data, **kills the JVM**, starts a new one on the same database and
re-verifies every balance and history length (`--phase=snapshot` / `--phase=verify`), plus a
fresh-JVM self-check that reads the account created by the previous process.

## 5. A real defect this integration check found

`audit_log.old_values/new_values` and `daily_reports.report_data` are `json` columns in the shipped
schema, but the entities declared `longtext`. Hibernate validation therefore refused to start the
application against MySQL:

```
Schema-validation: wrong column type encountered in column [new_values] in table [audit_log];
found [json (Types#LONGVARCHAR)], but expecting [longtext (Types#VARCHAR)]
```

Fixed by declaring the columns as `json` in the entity metadata. The schema was not modified.

## 6. Requirement mapping

`docs/traceability-matrix.xlsx` still maps FR/NFR requirements to code and tests. New evidence for
this round of work: `tests/persistence_test.py` (persistence, failure cases, restart) and
`tests/ui_e2e.js` (browser), both executed in CI.
