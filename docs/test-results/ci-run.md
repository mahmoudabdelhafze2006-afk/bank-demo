# Verification evidence — executed CI run

Generated from the GitHub Actions API for a run that actually executed; every result below
comes from the workflow, not from manual notes.

| | |
|---|---|
| Workflow | `build-and-test` |
| Branch | `feature/project-fixes-and-integration` |
| Commit | `12659d8be7b21b3181b4ffcf9aa092a455182c51` |
| Result | **SUCCESS** |
| Started (UTC) | 2026-12-04T15:35:39Z |
| Finished (UTC) | 2026-12-04T15:37:02Z |
| Run URL | <https://github.com/mahmoudabdelhafze2006-afk/bank-demo/actions/runs/47366535563> |

Two independent jobs run the same checks: one against **MySQL 8** with the shipped
`database/mysql/bank_system_sample.sql` imported, one against the **H2 file fallback**.
Both restart the backend in the middle of the test and verify the data afterwards.

## Job: MySQL 8 (production path)

Result: **SUCCESS** · 2026-12-04T15:35:42Z → 2026-12-04T15:37:01Z

| # | Step | Result |
|---|---|---|
| 1 | Set up job | ✅ passed |
| 2 | Initialize containers | ✅ passed |
| 3 | Run actions/checkout@v5 | ✅ passed |
| 4 | Set up JDK 17 | ✅ passed |
| 5 | Build the jar | ✅ passed |
| 6 | Check that the jar contains the schema AND the user interface | ✅ passed |
| 7 | Import the MySQL schema exactly as the README says | ✅ passed |
| 8 | Start the backend against MySQL (default profile, ddl-auto=validate) | ✅ passed |
| 9 | Regression smoke test | ✅ passed |
| 10 | Persistence test (logout/login + failure cases + ledger replay) | ✅ passed |
| 11 | Check the data with the mysql client (independent of the app) | ✅ passed |
| 12 | Install puppeteer (browser test) | ✅ passed |
| 13 | Browser end-to-end test of the real interface (headless Chrome) | ✅ passed |
| 14 | Self-check - one deposit written and read back (isolated) | ✅ passed |
| 15 | Restart snapshot | ✅ passed |
| 16 | Restart the backend (new JVM, same MySQL data) | ✅ passed |
| 17 | Self-check after the restart (fresh JVM reads data written by the old one) | ✅ passed |
| 18 | Verify persistence after the restart (MySQL) | ✅ passed |
| 19 | Upload logs (always) | ✅ passed |
| 36 | Post Set up JDK 17 | ✅ passed |
| 37 | Post Run actions/checkout@v5 | ✅ passed |
| 38 | Stop containers | ✅ passed |
| 39 | Complete job | ✅ passed |

## Job: H2 file fallback (zero-install path)

Result: **SUCCESS** · 2026-12-04T15:35:42Z → 2026-12-04T15:36:44Z

| # | Step | Result |
|---|---|---|
| 1 | Set up job | ✅ passed |
| 2 | Run actions/checkout@v5 | ✅ passed |
| 3 | Set up JDK 17 | ✅ passed |
| 4 | Build the jar (backend/pom.xml) | ✅ passed |
| 5 | Check that the jar contains the schema AND the user interface | ✅ passed |
| 6 | Create a brand-new H2 database once (schema + sample data) | ✅ passed |
| 7 | Start the backend (local profile, H2 file) | ✅ passed |
| 8 | The backend serves the interface | ✅ passed |
| 9 | Existing regression smoke test (39 endpoints/assertions) | ✅ passed |
| 10 | NEW persistence test - deposit/withdraw/transfer survive logout and login | ✅ passed |
| 11 | Install puppeteer (browser test) | ✅ passed |
| 12 | Browser end-to-end test of the real interface (headless Chrome) | ✅ passed |
| 13 | Self-check - one deposit written and read back (isolated) | ✅ passed |
| 14 | Write the restart snapshot | ✅ passed |
| 15 | RESTART the backend (same database file, new JVM) | ✅ passed |
| 16 | Self-check after the restart (fresh JVM reads data written by the old one) | ✅ passed |
| 17 | Diagnose the H2 database after the restart | ✅ passed |
| 18 | VERIFY persistence after the restart | ✅ passed |
| 19 | Publish the test report in the job summary | ✅ passed |
| 20 | Upload logs (always) | ✅ passed |
| 39 | Post Set up JDK 17 | ✅ passed |
| 40 | Post Run actions/checkout@v5 | ✅ passed |
| 41 | Complete job | ✅ passed |

## What the important steps prove

| Step | What it proves |
|---|---|
| Build the jar / Check that the jar contains the schema AND the user interface | The Maven module compiles and the packaged jar contains the H2 schema **and** the UI, so the restructured `frontend/`, `backend/`, `database/` folders still produce one runnable artifact. |
| Import the MySQL schema exactly as the README says | The documented commands work on a clean MySQL 8 server. |
| Start the backend against MySQL (default profile, ddl-auto=validate) | Hibernate's strict schema validation passes against the real MySQL schema (it used to fail on the `json`/`longtext` mismatch that was fixed) and the startup log shows `jdbc:mysql://127.0.0.1:3306/bank_system`. |
| The backend serves the interface | `GET /` returns the login page from the same Spring Boot process that serves `/api/**`. |
| Existing regression smoke test (39 endpoints/assertions) | The original behaviour is unchanged: roles, validation, history, reports, administration. |
| NEW persistence test - deposit/withdraw/transfer survive logout and login | Register/login/logout, deposit, withdraw, transfer, insufficient funds, unknown accounts, invalid amounts, unauthorised access, idempotent retries, and a ledger replay that must equal the stored balance. |
| Browser end-to-end test of the real interface (headless Chrome) | A real Chrome drives the real page: balances after a deposit and after a transfer are still correct after logging out and in again. |
| RESTART the backend / Restart the backend (new JVM) | The process is replaced (port verified free, new PID, H2 file lock released). On H2 this also proves the sample data is not re-applied on startup. |
| Self-check after the restart (fresh JVM reads data written by the old one) | A new JVM re-reads an account created by the previous JVM: balance and ledger row intact. |
| VERIFY persistence after the restart / Verify persistence after the restart (MySQL) | Every seeded balance and transaction-history length matches the snapshot taken before the restart. |

## Reproduce it yourself

```bash
mvn -B -f backend/pom.xml -DskipTests package
mysql -u root -p < database/mysql/bank_system_sample.sql     # MySQL path
mysql -u root -p < database/mysql/demo-passwords.sql
java -jar backend/target/bank-demo-1.0.0.jar
BASE=http://localhost:8080 python3 tests/persistence_test.py
BASE=http://localhost:8080 node tests/ui_e2e.js
```

The complete pipeline is `.github/workflows/build-and-test.yml`.
