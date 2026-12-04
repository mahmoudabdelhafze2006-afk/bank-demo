# Tests

All tests talk to a **running application** and a real database. Nothing is mocked.

| File | What it checks |
|---|---|
| `persistence_test.py` | the suite written for this project (~90 checks): register, login/logout, deposit, withdraw, transfer, insufficient funds, unknown accounts, invalid amounts, unauthorised access, idempotent retries, ledger replay = stored balance, and restart safety (`--phase=snapshot` / `--phase=verify` / `--phase=selfcheck` / `--phase=selfcheck-verify`) |
| `api_smoke_test.py` | the original regression suite (39 checks over every endpoint and role) |
| `ui_e2e.js` | headless Chrome drives the real page: deposit and transfer survive logout/login, a refused withdrawal moves nothing |
| `db/create-h2-db.sh` | creates the H2 database once (schema + seed) for CI and `run.sh --h2` |

```bash
# with the backend running on :8080 and the sample data loaded
BASE=http://localhost:8080 python3 tests/persistence_test.py
BASE=http://localhost:8080 python3 tests/api_smoke_test.py

# browser test (needs puppeteer)
npm install puppeteer && BASE=http://localhost:8080 node tests/ui_e2e.js

# restart safety
BASE=http://localhost:8080 python3 tests/persistence_test.py --phase=snapshot --snapshot restart-snapshot.json
#    stop the backend, start it again
BASE=http://localhost:8080 python3 tests/persistence_test.py --phase=verify --snapshot restart-snapshot.json
```

Exit code 0 = every check passed. The same scripts run in CI
(`.github/workflows/build-and-test.yml`) against MySQL 8 and against the H2 fallback.

These tests write rows (new users, transactions). On a throw-away database that is fine; if you run
them against a database you care about, reload the sample data afterwards or use a copy.
