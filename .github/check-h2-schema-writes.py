#!/usr/bin/env python3
"""
Guard rail: the H2 schema that Spring Boot runs on EVERY start must never contain a
statement that writes data (UPDATE / MERGE / INSERT / DELETE / TRUNCATE / ALTER ... SET).

Why: on the H2 fallback profile the script is executed each time the application boots.
A single `MERGE INTO accounts ... 5000.00` there re-seeds every balance on every restart,
which is exactly the "my transfer disappeared" bug this project fixed. The MySQL path uses
the original dump (a fresh-install script) and is not affected.

It also enforces that the entities read accounts.updated_at as read-only, i.e. that they
never send a value of their own for the column MySQL maintains with ON UPDATE.

Exit code 0 = safe, 1 = a forbidden statement was found.
"""
import re
import sys
import pathlib

FORBIDDEN = re.compile(r"\b(MERGE\s+INTO|INSERT\s+INTO|UPDATE\s+\w+\s+SET|DELETE\s+FROM|TRUNCATE)\b", re.I)

ROOT = pathlib.Path(__file__).resolve().parents[1]
root = pathlib.Path.cwd() if (pathlib.Path.cwd() / "database/h2/bank_system_h2_schema.sql").exists() else ROOT
schema = root / "database/h2/bank_system_h2_schema.sql"
problems = []

for i, line in enumerate(schema.read_text().splitlines(), 1):
    code = line.split("--")[0]          # ignore comments
    if FORBIDDEN.search(code):
        problems.append("%s:%d writes data on every startup: %s" % (schema.name, i, line.strip()))
    if re.search(r"\bALTER\s+TABLE\b[\s\S]*\bSET\b", code, re.I) and "updated_at" in code:
        problems.append("%s:%d sets updated_at on startup: %s" % (schema.name, i, line.strip()))

account_entity = root / "backend/src/main/java/com/example/bankdemo/model/Account.java"
entity = account_entity.read_text()
if not re.search(r'@Column\(name = "updated_at", insertable = false, updatable = false\)', entity):
    problems.append("Account.updated_at must stay insertable = false, updatable = false")

if problems:
    print("::error title=Unsafe H2 startup schema::" + " ;; ".join(problems)[:3500])
    print("\n".join(problems))
    sys.exit(1)
print("H2 startup schema is write-free; Account.updated_at is read-only. OK")
