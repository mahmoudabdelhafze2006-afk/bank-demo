# Bank Transaction System (Classroom Bank Demo)

A full-stack banking transaction system built for a software-testing course project.

| Layer | Technology |
|---|---|
| Frontend | HTML + CSS + vanilla JavaScript (`fetch`, no framework) |
| Backend | Java 11+ / Spring Boot 2.7 (Web, Data JPA, Validation) |
| Database | **MySQL 8** (`bank_system`, 6 tables) — an embedded H2 file is available as a zero-install fallback |

> ⚠️ **Teaching demo. All names, accounts and balances are fictional. No real bank, no real money.**

The project was reorganised into three clearly separated sections and the money-handling code was
fixed so that **every deposit, withdrawal and transfer is committed to the database** and survives a
logout, a login and a full backend restart. The original, unmodified project is preserved on the
branch `backup/before-refactoring` (see [Restoring the original project](#restoring-the-original-project)).

---

## 1. Folder structure

```
Bank-Transaction-System/
├── frontend/                  # the browser application (no build step needed)
│   ├── src/
│   │   ├── index.html         # single page: login, register, tabs per role
│   │   ├── app.js             # all API calls (fetch), rendering, error handling
│   │   └── style.css
│   ├── build.js               # optional: packages a static copy into frontend/dist
│   └── README.md
├── backend/                   # the Java application (Maven module)
│   ├── pom.xml
│   └── src/main/
│       ├── java/com/example/bankdemo/
│       │   ├── BankDemoApplication.java
│       │   ├── model/         # JPA entities: User, Account, Transaction, AuditLog, FraudFlag, DailyReport
│       │   ├── repo/          # Spring Data repositories (the SQL lives here)
│       │   ├── service/       # business logic: LedgerService, AuthService, AdminService, ReportService
│       │   └── web/           # REST controllers, auth interceptor, CORS, error handling
│       └── resources/
│           ├── application.properties         # MySQL (default profile)
│           ├── application-local.properties   # H2 file (fallback, no MySQL needed)
│           └── application-prod.properties    # H2 file on a mounted volume (Docker)
├── database/
│   ├── mysql/
│   │   ├── bank_system_sample.sql      # the original schema + sample rows (import this)
│   │   ├── demo-passwords.sql          # sets the classroom password Demo@1234
│   │   └── migrations/                 # OPTIONAL additive migrations (not required) + rollbacks
│   ├── h2/
│   │   ├── bank_system_h2_schema.sql   # schema only, idempotent (runs on every start)
│   │   └── bank_system_h2_seed.sql     # sample rows, loaded ONCE on a new database
│   └── README.md                       # database setup, in detail
├── tests/
│   ├── persistence_test.py    # the test suite used to verify this project (stdlib only)
│   ├── api_smoke_test.py      # the original regression suite (39 checks)
│   ├── ui_e2e.js              # optional browser test (puppeteer-core)
│   └── db/create-h2-db.sh     # creates the H2 database once (used by CI and run.sh)
├── api/postman_collection.json
├── docs/                      # GitHub Pages landing page + integration proof
├── backup/restore-kit/        # offline copies of the ORIGINAL project + checksums
├── run.sh / run.bat / build.sh / build.bat
├── Dockerfile / docker-entrypoint.sh / render.yaml
├── .env.example
└── README.md
```

`backend/` and `frontend/` only meet through the REST API (`/api/**`). The frontend contains no SQL,
no database credentials and no business rules about money; the backend is the only place a balance
can change.

---

## 2. What you need installed

| Software | Version | Why |
|---|---|---|
| **JDK** | 17 (11 works) | to run the backend — <https://adoptium.net/temurin/releases/?version=17> |
| **MySQL Server** | 8.x | the database — <https://dev.mysql.com/downloads/installer/> (choose "MySQL Server 8" + "MySQL Workbench") |
| **Maven** *or* the Maven Wrapper | 3.6+ | only to build; the Docker path needs nothing |
| A browser | any | Chrome / Edge / Firefox |

Nothing else — no Node.js, no Python, no Tomcat. (Node/Python are only used by the optional test
scripts and the static-build script.)

---

## 3. Quick start on Windows (MySQL — the real setup)

These are the exact steps; each one is also automated by `run.bat`.

**1. Install MySQL 8** and remember the `root` password you set during installation.

**2. Import the schema** (once). Open **MySQL 8.0 Command Line Client** (or PowerShell) and run:

```bat
mysql -u root -p < database\mysql\bank_system_sample.sql
mysql -u root -p < database\mysql\demo-passwords.sql
```

The first file creates the database `bank_system` with the 6 tables and the sample rows.
It starts with `DROP TABLE IF EXISTS`, so **only run it on a fresh installation** — never on a
database whose data you want to keep. The second file sets the classroom password `Demo@1234`.

**3. Tell the application where the database is.** Copy the example file and edit the password:

```bat
copy .env.example .env
```

| Variable | Value for a default local MySQL |
|---|---|
| `DB_URL` | `jdbc:mysql://localhost:3306/bank_system?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC` |
| `DB_USERNAME` | `root` |
| `DB_PASSWORD` | *your MySQL root password* |

`run.bat` does not read `.env`: it asks for the password and exports the variables for you, which is
the simplest path. If you prefer to start the app yourself, set the three variables in PowerShell:

```powershell
$env:DB_URL="jdbc:mysql://localhost:3306/bank_system?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
$env:DB_USERNAME="root"
$env:DB_PASSWORD="your-password"
```

**4. Build and run:**

```bat
build.bat            :: builds backend\target\bank-demo-1.0.0.jar
run.bat              :: asks for the MySQL password, then starts the application
```

Or without the scripts:

```bat
mvn -f backend\pom.xml -DskipTests package
java -jar backend\target\bank-demo-1.0.0.jar
```

**5. Open <http://localhost:8080>** and log in.

### Verify the database connection in the log

At startup the backend prints which database it is using and what is stored there:

```
[db-check] connected to: jdbc:mysql://localhost:3306/bank_system (...) user=root@localhost
[db-check] rows: users=5 accounts=3 transactions=5
[db-check] current balances: EGP-001-1234567890=5000.00, EGP-002-0987654321=3000.00, EGP-003-5555555555=10000.00
```

If the URL differs from the database you inspect in MySQL Workbench, that difference **is** the
"my transaction disappeared" bug — fix `DB_URL`.

### Sample users

Password for all five: **`Demo@1234`**

| Username | Role | Can do |
|---|---|---|
| `customer1` | CUSTOMER | own balances, deposit, withdraw, transfer, history |
| `teller1` | TELLER | find an account, deposit/withdraw for a customer |
| `manager1` | MANAGER | daily reports, fraud flags, all transactions, audit log |
| `admin1` | ADMIN | create/disable users, change roles, open accounts |
| `auditor1` | AUDITOR | audit log, all transactions, fraud flags (read only) |

New users can also sign themselves up on the login page; they always get the CUSTOMER role and one
account at `0.00 EGP`.

---

## 4. Run without MySQL (embedded H2 file)

If you only want to see the application work, or MySQL is not installed:

```bash
./run.sh --h2                       # Linux / macOS
```

```bat
windows\run.bat                     :: Windows: build the jar, copy it next to run.bat, double-click
```

The database is a file in `./data/bank_system.mv.db`, created once with the same sample data. It is
**not** re-seeded on restart (that was a real bug — see §9). `windows\reset-data.bat` deletes the
file if you ever want the sample data back.

This mode is a convenience fallback. **MySQL is the database this project is built for.**

---

## 5. Run in Docker / deploy

```bash
docker build -t bank-demo .
docker run -p 8080:8080 -v bankdata:/app/data -e JAVA_OPTS=-XX:MaxRAMPercentage=75 bank-demo
```

`-v bankdata:/app/data` is **required for persistence**: the database is a file, and a container
without a volume throws it away on every redeploy. `DEPLOY.md` covers Render and Fly.io, and passing
`DB_URL`/`DB_USERNAME`/`DB_PASSWORD` to use a managed MySQL instead.

---

## 6. Tests

Everything below runs against a **running application** and a real database — no mocks.

```bash
# The suite written for this project: persistence, failure cases and restart safety (~90 checks)
BASE=http://localhost:8080 python3 tests/persistence_test.py

# The original regression suite (39 checks over every endpoint and role)
BASE=http://localhost:8080 python3 tests/api_smoke_test.py

# Postman collection (import api/postman_collection.json, or:)
npx newman run api/postman_collection.json --env-var baseUrl=http://localhost:8080

# Prove that a backend restart loses nothing (run the two phases around a restart)
BASE=http://localhost:8080 python3 tests/persistence_test.py --phase=snapshot --snapshot restart-snapshot.json
#   ... stop the backend, start it again ...
BASE=http://localhost:8080 python3 tests/persistence_test.py --phase=verify --snapshot restart-snapshot.json
```

`persistence_test.py` is the script that was used to verify the fixes. It covers: registration,
login/logout, deposits, withdrawals, transfers between two accounts, insufficient funds, unknown
receivers, invalid amounts, unauthorised access, idempotent retries, and a full ledger replay that
must equal the stored balance. Exit code 0 means every check passed.

The same scripts run in GitHub Actions (`.github/workflows/build-and-test.yml`) twice: once against
**MySQL 8** with the shipped schema imported as documented, and once against the H2 fallback. Both
jobs also restart the backend and re-verify the data.

---

## 7. API overview

| Method & path | Who | What |
|---|---|---|
| `POST /api/auth/register` | public | create a CUSTOMER + their first account |
| `POST /api/auth/login` · `POST /api/auth/logout` · `GET /api/auth/me` | public / session | session handling |
| `GET /api/accounts/mine` | CUSTOMER | own accounts with the current balance |
| `GET /api/accounts/{number}` | owner / staff | one balance |
| `GET /api/accounts/{number}/transactions?from=&to=` | owner / staff | history |
| `GET /api/accounts/search?number=` | TELLER, MANAGER, ADMIN | find an account |
| `POST /api/transactions/deposit` / `withdraw` | CUSTOMER (own), TELLER | money in / out |
| `POST /api/transactions/transfer` | CUSTOMER (own), TELLER | move money between two accounts |
| `GET /api/reports/daily?date=` · `POST /api/reports/daily` | MANAGER, ADMIN | daily report |
| `GET /api/fraud-flags` · `POST /api/fraud-flags/{id}/review` | MANAGER, AUDITOR | fraud flags |
| `GET /api/audit-log` · `GET /api/transactions` | AUDITOR, MANAGER | append-only views |
| `GET/POST/PATCH /api/admin/users` · `POST /api/admin/accounts` | ADMIN | user administration |

Money endpoints accept an optional `Idempotency-Key` request header. When a client retries with the
same key inside 60 s, the backend returns the transaction it already committed instead of moving the
money twice (implemented against the ledger itself, so no schema change is needed).

---

## 8. Configuration reference

All settings have safe defaults; override them with environment variables (see `.env.example`).

| Variable | Default | Meaning |
|---|---|---|
| `DB_URL` | `jdbc:mysql://localhost:3306/bank_system?...` | the MySQL database to use |
| `DB_USERNAME`, `DB_PASSWORD` | `root`, empty | credentials — **never committed** |
| `PORT` | `8080` | HTTP port |
| `DB_PATH` | `./data/bank_system` | H2 file base (fallback profiles only) |
| `FRAUD_THRESHOLD` | `1000.00` | amount that creates a fraud flag |
| `LOCK_MINUTES` | `15` | lock time after 3 failed logins |
| `CORS_ORIGINS` | empty | extra browser origins allowed to call `/api/**` |
| `SESSION_COOKIE_SAME_SITE` | `strict` | set to `none` (HTTPS) only for a cross-origin UI |
| `FAIL_TRANSFER_AFTER_DEBIT` | `false` | test switch: force a transfer to fail *after* the debit |

---

## 9. Bug fixes in this version

**Symptom:** a transfer of 2 000 from a 5 000 balance left 3 000, then the balance was back to
5 000 after logging out and in.

**Root causes found and fixed**

1. **Startup re-seeded the database.** The H2 fallback profile ran the sample-data script on *every*
   start (`spring.sql.init.mode=always`), which `MERGE`d `accounts ... 5000.00`. Every restart put the
   sample balances back. → schema-only, idempotent script on start; sample rows loaded once.
2. **Read-modify-write balances.** The code loaded an entity, added to the value in Java and saved it,
   so two concurrent requests could overwrite each other. → one atomic statement for every balance
   change: `UPDATE accounts SET balance = balance + ? WHERE id = ? AND balance + ? >= 0`.
3. **A failed withdrawal committed.** `@Transactional(noRollbackFor = ApiException.class)` on
   `withdraw` meant an insufficient-funds attempt *committed* its transaction. → rollback, and the
   FAILED ledger row is written afterwards in its own transaction.
4. **`ddl-auto=validate` could never pass on MySQL.** `audit_log.old_values/new_values` and
   `daily_reports.report_data` are `json` columns, but the entities declared `longtext`, so the
   application refused to start against MySQL. → entity metadata aligned with the shipped schema.
5. **No idempotency.** A double click or a retried request moved the money twice. → optional
   `Idempotency-Key` support.

**Guarantees now**

* A deposit/withdrawal/transfer is **one database transaction**: balance update, ledger row(s),
  audit row(s) and the fraud flag commit together or not at all.
* Account rows are locked (`SELECT ... FOR UPDATE`); a transfer locks both rows in a fixed order to
  avoid deadlocks, and the second leg cannot fail unnoticed.
* Balances are always read from the database — never from the browser, a session or a static field.
* Database errors are reported as `503` *"the operation was rolled back, no money moved"*.
* A failed operation never changes a balance (verified by the test suite).

**Known limitations (stated honestly)**

* On the H2 fallback profile, `accounts.updated_at` keeps its insert value (H2 has no
  `ON UPDATE CURRENT_TIMESTAMP`). Nothing reads it; MySQL — the real database — behaves correctly.
* The audit log is append-only by API design, not by database trigger, unless you apply the optional
  `database/mysql/migrations/001_*.sql`.
* Session state is in memory: restarting the backend logs everybody out (balances are unaffected).

---

## 10. Restoring the original project

The untouched original is on GitHub and in `backup/restore-kit/`:

* branch `backup/before-refactoring` and tag `backup/original-before-refactoring` (= `main` @ `fe9b0c4`)
* `backup/restore-kit/bank-demo-original-*.bundle` (git bundles) and `…-source.zip` (plain files)
* checksums in `backup/restore-kit/SHA256SUMS`

```bash
git clone https://github.com/mahmoudabdelhafze2006-afk/bank-demo.git restore
cd restore && git checkout backup/before-refactoring
```

Full instructions, including how to put the original back on `main` without a force-push, are in
`backup/restore-kit/RESTORE.md`.

---

## 11. URLs

| What | URL |
|---|---|
| GitHub repository | <https://github.com/mahmoudabdelhafze2006-afk/bank-demo> |
| GitHub Pages (static landing page, **not** the running app) | <https://mahmoudabdelhafze2006-afk.github.io/bank-demo/> |
| The running application | `http://localhost:8080` after you start it |

GitHub Pages can only serve files. It cannot run Java or MySQL, so the application itself must run
locally or in a container (see §5). Earlier versions of that page imitated the application in the
browser, which made transfers look successful while saving nothing; that imitation was removed.

---

## Licence / data

Sample data only. The schema comes from the course material; nothing here is production banking code.
