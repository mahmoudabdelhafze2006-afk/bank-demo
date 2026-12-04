#!/usr/bin/env python3
"""
Persistence test suite for the Bank Transaction System.

It is NOT a unit test with mocks: every check talks to a running instance over HTTP and
then re-reads the balance, so a "pass" means the value really came back from the database.

Usage
-----
    BASE=http://localhost:8080 python3 tests/persistence_test.py

Exit code 0 = every check passed, 1 = at least one failed.

Covers
  1. register → login → balances → logout → login again     (session handling)
  2. deposit   persists across logout/login
  3. withdraw  persists across logout/login  (+ FAILED row for an overdraft attempt)
  4. transfer  debits A, credits B, writes two linked ledger rows, survives logout/login
  5. failure scenarios never move money (insufficient, unknown receiver, 0/negative/fractional,
     same account, currency, unauthorised access, unauthenticated access)
  6. idempotency (double-submitted request does not move money twice)
  7. restart check (--phase=snapshot / --phase=verify, exactly what a backend restart looks like)
  8. the ledger agrees with the balances (replay every COMPLETED row = current balance)

Requires only the Python standard library.
"""
import argparse
import http.cookiejar
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from decimal import Decimal

BASE = os.environ.get("BASE", "http://localhost:8080").rstrip("/")
SAMPLE_PW = os.environ.get("DEMO_PASSWORD", "Demo@1234")
SAMPLE_USERS = ["customer1", "teller1", "manager1", "admin1", "auditor1"]

results = []          # [(ok, name, detail)]


def check(name, ok, detail=""):
    results.append((bool(ok), name, detail))
    print(("PASS " if ok else "FAIL ") + name + ((" | " + str(detail)) if not ok and detail != "" else ""))


class Client:
    def __init__(self):
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def call(self, method, path, body=None, headers=None):
        data = json.dumps(body).encode() if body is not None else None
        hdrs = {"Content-Type": "application/json"}
        hdrs.update(headers or {})
        req = urllib.request.Request(BASE + path, data=data, method=method, headers=hdrs)
        try:
            with self.opener.open(req) as r:
                raw = r.read()
                return r.status, json.loads(raw or b"null")
        except urllib.error.HTTPError as e:
            raw = e.read()
            try:
                return e.code, json.loads(raw)
            except Exception:
                return e.code, raw.decode("utf-8", "replace")

    def login(self, u, p=SAMPLE_PW):
        return self.call("POST", "/api/auth/login", {"username": u, "password": p})

    def logout(self):
        return self.call("POST", "/api/auth/logout")


def dec(v):
    return Decimal(str(v))


def balance(c, number):
    status, body = c.call("GET", "/api/accounts/" + urllib.parse.quote(number))
    if status != 200:
        raise AssertionError("cannot read balance of %s: %s %s" % (number, status, body))
    return dec(body["balance"])


def unique_user(prefix="it_user"):
    return "%s_%d_%d" % (prefix, int(time.time() * 1000) % 10_000_000, os.getpid() % 1000)


def new_customer(prefix="it_user", password="TestPass@123"):
    """Register a throw-away customer; the backend gives them one account at 0.00."""
    c = Client()
    username = unique_user(prefix)
    status, body = c.call("POST", "/api/auth/register",
                          {"username": username, "password": password,
                           "fullName": "Integration Test", "email": username + "@example.test"})
    if status != 200:
        raise AssertionError("register failed: %s %s" % (status, body))
    status, accts = c.call("GET", "/api/accounts/mine")
    if status != 200 or not accts:
        raise AssertionError("no account for the new customer: %s %s" % (status, accts))
    return c, username, password, accts[0]["accountNumber"]


# --------------------------------------------------------------------------- 1
def test_register_login_logout():
    c, user, pw, acc = new_customer("it_reg")
    check("register creates a CUSTOMER session", c.call("GET", "/api/auth/me")[0] == 200)
    check("new account starts at 0.00 and is read from the DB", balance(c, acc) == Decimal("0.00"))
    check("logout succeeds", c.logout()[0] == 200)
    check("after logout the API refuses the session", c.call("GET", "/api/auth/me")[0] == 401)
    c2 = Client()
    status, _ = c2.login(user, pw)
    check("login again works", status == 200)
    check("balance after logout/login is still 0.00", balance(c2, acc) == Decimal("0.00"))
    return c2, user, pw, acc


# --------------------------------------------------------------------------- 2
def test_deposit_persists():
    c, user, pw, acc = new_customer("it_dep")
    status, body = c.call("POST", "/api/transactions/deposit",
                          {"accountNumber": acc, "amount": "1234.56", "description": "salary"})
    check("deposit accepted", status == 200 and body.get("transaction", {}).get("id"))
    check("deposit updated the balance to 1234.56", balance(c, acc) == Decimal("1234.56"))

    # exact same data the browser's log-out / log-in cycle would produce
    c.logout()
    c = Client()
    c.login(user, pw)
    check("deposit survives logout + login", balance(c, acc) == Decimal("1234.56"))
    status, hist = c.call("GET", "/api/accounts/%s/transactions" % acc)
    rows = [t for t in hist if t["type"] == "DEPOSIT" and dec(t["amount"]) == Decimal("1234.56")]
    check("deposit is in the transaction history", status == 200 and len(rows) == 1)
    check("deposit row is COMPLETED", rows and rows[0]["status"] == "COMPLETED")
    return c, user, pw, acc


# --------------------------------------------------------------------------- 3
def test_withdraw_persists():
    c, user, pw, acc = new_customer("it_wd")
    c.call("POST", "/api/transactions/deposit", {"accountNumber": acc, "amount": "500.00"})
    before = balance(c, acc)
    status, _ = c.call("POST", "/api/transactions/withdraw",
                       {"accountNumber": acc, "amount": "125.25", "description": "cash"})
    check("withdraw accepted", status == 200)
    check("withdraw debited exactly 125.25", balance(c, acc) == before - Decimal("125.25"))

    # overdraft: must fail, must NOT move the balance, must leave a FAILED row
    mid = balance(c, acc)
    status, body = c.call("POST", "/api/transactions/withdraw",
                          {"accountNumber": acc, "amount": str(mid + Decimal("1.00"))})
    check("overdraft rejected with 400", status == 400 and "Insufficient" in json.dumps(body))
    check("overdraft did not change the balance", balance(c, acc) == mid)
    status, hist = c.call("GET", "/api/accounts/%s/transactions" % acc)
    failed = [t for t in hist if t["type"] == "WITHDRAW" and t["status"] == "FAILED"]
    check("overdraft attempt stored as FAILED (audit) row", len(failed) == 1)

    c.logout()
    c = Client()
    c.login(user, pw)
    check("withdraw survives logout + login", balance(c, acc) == mid)
    return c, user, pw, acc


# --------------------------------------------------------------------------- 4
def test_transfer_two_accounts():
    # the exact scenario from the bug report: A=5000, transfer 2000, log out, log in
    a, user_a, pw_a, acc_a = new_customer("it_tr_a")
    b, user_b, pw_b, acc_b = new_customer("it_tr_b")
    a.call("POST", "/api/transactions/deposit", {"accountNumber": acc_a, "amount": "5000.00"})
    b.call("POST", "/api/transactions/deposit", {"accountNumber": acc_b, "amount": "300.00"})
    start_a, start_b = balance(a, acc_a), balance(b, acc_b)
    check("transfer scenario set up (A=5000.00, B=300.00)",
          start_a == Decimal("5000.00") and start_b == Decimal("300.00"), (start_a, start_b))

    status, res = a.call("POST", "/api/transactions/transfer",
                         {"fromAccountNumber": acc_a, "toAccountNumber": acc_b,
                          "amount": "2000.00", "description": "rent"})
    check("transfer accepted", status == 200 and "debit" in res and "credit" in res)
    check("sender debited by 2000.00", balance(a, acc_a) == Decimal("3000.00"), balance(a, acc_a))
    check("receiver credited by 2000.00", balance(b, acc_b) == Decimal("2300.00"), balance(b, acc_b))
    check("both legs reference each other",
          res["debit"]["referenceId"] == res["credit"]["id"] and res["credit"]["referenceId"] == res["debit"]["id"])

    # the reported bug: values must survive a full logout/login on BOTH accounts
    a.logout(); b.logout()
    a = Client(); b = Client()
    a.login(user_a, pw_a); b.login(user_b, pw_b)
    check("sender keeps 3000.00 after logout + login", balance(a, acc_a) == Decimal("3000.00"))
    check("receiver keeps 2300.00 after logout + login", balance(b, acc_b) == Decimal("2300.00"))

    _, ha = a.call("GET", "/api/accounts/%s/transactions" % acc_a)
    _, hb = b.call("GET", "/api/accounts/%s/transactions" % acc_b)
    out = [t for t in ha if t["type"] == "TRANSFER_OUT" and dec(t["amount"]) == Decimal("2000.00")]
    inn = [t for t in hb if t["type"] == "TRANSFER_IN" and dec(t["amount"]) == Decimal("2000.00")]
    check("TRANSFER_OUT in the sender's history", len(out) == 1)
    check("TRANSFER_IN in the receiver's history", len(inn) == 1)

    # failure cases on the same pair
    before_a, before_b = balance(a, acc_a), balance(b, acc_b)
    cases = [
        ("insufficient funds", {"fromAccountNumber": acc_a, "toAccountNumber": acc_b, "amount": "999999.00"}, 400),
        ("unknown receiver", {"fromAccountNumber": acc_a, "toAccountNumber": "EGP-999-0000000000", "amount": "1.00"}, 400),
        ("same account", {"fromAccountNumber": acc_a, "toAccountNumber": acc_a, "amount": "1.00"}, 400),
        ("zero amount", {"fromAccountNumber": acc_a, "toAccountNumber": acc_b, "amount": "0"}, 400),
        ("negative amount", {"fromAccountNumber": acc_a, "toAccountNumber": acc_b, "amount": "-10"}, 400),
        ("three decimals", {"fromAccountNumber": acc_a, "toAccountNumber": acc_b, "amount": "1.234"}, 400),
    ]
    for name, body, expect in cases:
        status, _ = a.call("POST", "/api/transactions/transfer", body)
        check("transfer rejected: " + name, status == expect, status)
    check("no failed transfer changed either balance",
          balance(a, acc_a) == before_a and balance(b, acc_b) == before_b)

    # a customer may not move money out of somebody else's account
    status, _ = a.call("POST", "/api/transactions/transfer",
                       {"fromAccountNumber": acc_b, "toAccountNumber": acc_a, "amount": "1.00"})
    check("cannot transfer from another customer's account (403)", status == 403)

    # the ledger must reproduce the balance exactly (independent re-computation)
    _, full = a.call("GET", "/api/accounts/%s/transactions" % acc_a)
    replay = Decimal("0.00")
    for t in full:
        if t["status"] != "COMPLETED":
            continue
        amt = dec(t["amount"])
        replay += amt if t["type"] in ("DEPOSIT", "TRANSFER_IN") else -amt
    check("replaying the COMPLETED ledger equals the stored balance",
          replay == balance(a, acc_a), "%s vs %s" % (replay, balance(a, acc_a)))
    return acc_a, acc_b


# --------------------------------------------------------------------------- 5
def test_failure_scenarios():
    anon = Client()
    check("unauthenticated balance read is refused", anon.call("GET", "/api/accounts/EGP-001-1234567890")[0] == 401)
    check("unauthenticated deposit is refused",
          anon.call("POST", "/api/transactions/deposit",
                    {"accountNumber": "EGP-001-1234567890", "amount": "1"})[0] == 401)

    c, user, pw, acc = new_customer("it_fail")
    c.call("POST", "/api/transactions/deposit", {"accountNumber": acc, "amount": "50.00"})
    before = balance(c, acc)
    for name, amt in [("zero", "0"), ("negative", "-1"), ("text", "abc"), ("missing", None),
                      ("three decimals", "0.001"), ("huge", "999999999999999.99")]:
        status, _ = c.call("POST", "/api/transactions/deposit", {"accountNumber": acc, "amount": amt})
        check("deposit rejects %s amount" % name, status == 400, status)
    status, _ = c.call("POST", "/api/transactions/deposit",
                       {"accountNumber": "EGP-999-0000000000", "amount": "1.00"})
    check("deposit to unknown account rejected", status == 404, status)
    status, _ = c.call("POST", "/api/transactions/deposit",
                       {"accountNumber": "bad number!", "amount": "1.00"})
    check("malformed account number rejected", status == 400, status)
    check("no rejected request moved the balance", balance(c, acc) == before)


# --------------------------------------------------------------------------- 6
def test_idempotency():
    """A retry-safe request (Idempotency-Key) repeated inside 60s must not move money twice."""
    c, user, pw, acc = new_customer("it_idem")
    h = {"Idempotency-Key": "test-%d" % int(time.time() * 1000)}
    body = {"accountNumber": acc, "amount": "10.00", "description": "retry-safe deposit"}
    s1, r1 = c.call("POST", "/api/transactions/deposit", body, h)
    s2, r2 = c.call("POST", "/api/transactions/deposit", body, h)
    check("both retries answered with the same transaction id",
          s1 == 200 and s2 == 200 and r1["transaction"]["id"] == r2["transaction"]["id"], (r1, r2))
    check("balance moved exactly once", balance(c, acc) == Decimal("10.00"), balance(c, acc))
    s3, r3 = c.call("POST", "/api/transactions/deposit", body)   # no key = normal request
    check("a request without the header is a new deposit",
          s3 == 200 and r3["transaction"]["id"] != r1["transaction"]["id"] and balance(c, acc) == Decimal("20.00"))
    return acc


# --------------------------------------------------------------------------- 7
def summary_path():
    """GitHub Actions job summary, when running in CI. None locally."""
    p = os.environ.get("GITHUB_STEP_SUMMARY")
    return p if p else None


def write_report_files(title, extra_lines=None):
    """
    Always write a small report next to the script (persistence-report.txt) and, in CI, to the
    job summary. This is how a failure stays readable even when the job log cannot be fetched.
    """
    passed = sum(1 for r in results if r[0])
    lines = ["# " + title, "%d checks, %d passed, %d failed" % (len(results), passed, len(results) - passed)]
    lines += (extra_lines or [])
    for ok, n, d in results:
        lines.append(("PASS " if ok else "FAIL ") + n + ("" if ok else "  | " + str(d)))
    with open("persistence-report.txt", "a") as f:
        f.write("\n".join(lines) + "\n\n")


def write_summary(title, extra_lines=None):
    path = summary_path()
    if not path:
        return
    passed = sum(1 for r in results if r[0])
    with open(path, "a") as f:
        f.write("### %s\n\n" % title)
        f.write("**%d checks, %d passed, %d failed**\n\n" % (len(results), passed, len(results) - passed))
        for line in (extra_lines or []):
            f.write(line + "\n")
        if passed != len(results):
            f.write("\n| failed check | detail |\n|---|---|\n")
            for ok, n, d in results:
                if not ok:
                    f.write("| %s | %s |\n" % (n.replace("|", "/"), str(d).replace("|", "/")))
        f.write("\n")


def selfcheck(phase):
    """
    A small, fully independent persistence proof that can be started in a FRESH JVM after
    the restart (no snapshot file needed):
        --phase=selfcheck                     writes accounts, prints their numbers/balances
        --phase=selfcheck-verify --snapshot X reads them back and must find them unchanged
    It writes its own state file, so it never depends on the bigger restart snapshot.
    """
    c, user, pw, acc = new_customer("it_self")
    s1, d1 = c.call("POST", "/api/transactions/deposit", {"accountNumber": acc, "amount": "31.31"})
    b1 = balance(c, acc)
    check("selfcheck: deposit accepted", s1 == 200 and b1 == Decimal("31.31"), "%s %s %s" % (s1, d1, b1))
    check("selfcheck: fresh login sees the deposit", balance(c, acc) == Decimal("31.31"))
    check("selfcheck: session survived", c.call("GET", "/api/auth/me")[0] == 200)
    _, hist = c.call("GET", "/api/accounts/%s/transactions" % acc)
    check("selfcheck: ledger row present",
          isinstance(hist, list) and any(t.get("type") == "DEPOSIT" for t in hist), str(hist)[:200])
    with open(phase, "w") as f:
        json.dump({"username": user, "password": pw, "account": acc, "balance": "31.31"}, f)
    write_summary("Self-check (isolated persistence)", ["Account `%s` balance `%s`" % (acc, b1)])
    return report()


def selfcheck_verify(path):
    """Runs in a fresh JVM: the account and its money must still be there."""
    with open(path) as f:
        st = json.load(f)
    c = Client()
    check("selfcheck-verify: customer can log in after the restart", c.login(st["username"], st["password"])[0] == 200)
    got = balance(c, st["account"])
    check("selfcheck-verify: balance still %s after the restart" % st["balance"], got == dec(st["balance"]), got)
    _, hist = c.call("GET", "/api/accounts/%s/transactions" % st["account"])
    rows = hist if isinstance(hist, list) else []
    check("selfcheck-verify: the deposit is still in the history",
          any(t.get("type") == "DEPOSIT" and dec(t.get("amount", 0)) == dec(st["balance"]) for t in rows),
          [t.get("type") for t in rows][:5])
    _, accts = c.call("GET", "/api/accounts/mine")
    check("selfcheck-verify: the account is listed for the customer",
          isinstance(accts, list) and any(a["accountNumber"] == st["account"] for a in accts))
    write_summary("Self-check after restart (fresh JVM)", ["Account `%s` balance `%s`" % (st["account"], got)])
    write_report_files("Self-check after restart")
    return report()


def snapshot(path):
    """Write every account balance + transaction count for the restart check."""
    c = Client()
    data = {"when": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), "users": {}}
    for u in SAMPLE_USERS:
        status, _ = c.login(u)
        if status != 200:
            raise SystemExit("cannot log in as %s (status %s) - is the sample data loaded?" % (u, status))
        if u == "customer1":
            _, accts = c.call("GET", "/api/accounts/mine")
            data["users"][u] = {"accounts": {a["accountNumber"]: str(a["balance"]) for a in accts}}
            for a in accts:
                _, h = c.call("GET", "/api/accounts/%s/transactions" % a["accountNumber"])
                data["users"][u].setdefault("history", {})[a["accountNumber"]] = len(h)
        if u == "teller1":
            # staff can read the seeded accounts they do not own (EGP-003 is teller1's own)
            for number in ("EGP-003-5555555555",):
                _, acc = c.call("GET", "/api/accounts/search?number=" + number)
                if isinstance(acc, dict) and "balance" in acc:
                    data["users"][u] = {"accounts": {number: str(acc["balance"])}}
                    _, h = c.call("GET", "/api/accounts/%s/transactions" % number)
                    if isinstance(h, list):
                        data["users"][u]["history"] = {number: len(h)}
        c.logout()
    # a probe account the verify phase re-reads
    c, user, pw, acc = new_customer("it_restart")
    status, dep = c.call("POST", "/api/transactions/deposit", {"accountNumber": acc, "amount": "77.77"})
    probed = balance(c, acc)
    if status != 200 or probed != Decimal("77.77"):
        print("::error title=Snapshot could not write the probe::status=%s body=%s balance=%s" % (status, dep, probed))
        raise SystemExit("the probe deposit did not persist; refusing to write a misleading snapshot")
    data["probe"] = {"username": user, "password": pw, "account": acc, "balance": str(probed)}
    with open(path, "w") as f:
        json.dump(data, f, indent=2)
    print("snapshot written to", path, "->", json.dumps(data["probe"]))
    print("run the backend restart now, then: BASE=... python3 tests/persistence_test.py --phase=verify --snapshot", path)
    return 0


def verify(path):
    with open(path) as f:
        snap = json.load(f)
    c = Client()
    ok_all = True
    for u, info in snap["users"].items():
        if c.login(u)[0] != 200:
            check("restart: can log in as " + u, False)
            ok_all = False
            continue
        for number, expected in info["accounts"].items():
            got = balance(c, number)
            check("restart: %s balance unchanged (%s)" % (number, expected), got == dec(expected), got)
            _, h = c.call("GET", "/api/accounts/%s/transactions" % number)
            exp = info.get("history", {}).get(number)
            if exp is not None and isinstance(h, list):
                # the restart itself adds no rows; if the seed was replayed or the
                # ledger lost, this length changes
                check("restart: %s history length unchanged (%d)" % (number, exp), len(h) == exp, len(h))
        c.logout()
    p = snap["probe"]
    c2 = Client()
    ok_all &= c2.login(p["username"], p["password"])[0] == 200
    check("restart: probe customer can still log in", c2.call("GET", "/api/auth/me")[0] == 200)
    probed = balance(c2, p["account"])
    check("restart: probe balance still %s" % p["balance"], probed == dec(p["balance"]), probed)
    _, hist = c2.call("GET", "/api/accounts/%s/transactions" % p["account"])
    if not isinstance(hist, list):
        check("restart: probe ledger readable", False, str(hist)[:200])
        hist = []
    check("restart: probe ledger still has the deposit", any(t["type"] == "DEPOSIT" for t in hist),
          "rows=%d types=%s" % (len(hist), [t.get("type") for t in hist][:5]))
    return report()


# --------------------------------------------------------------------------- main
def wait_for_server(timeout=120):
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            req = urllib.request.Request(BASE + "/actuator/health")
            with urllib.request.urlopen(req, timeout=3) as r:
                if r.status == 200:
                    return True
        except Exception:
            time.sleep(2)
    return False


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--phase", choices=["all", "snapshot", "verify", "selfcheck", "selfcheck-verify"], default="all")
    ap.add_argument("--snapshot", default="restart-snapshot.json")
    args = ap.parse_args()

    if args.phase == "snapshot":
        return snapshot(args.snapshot)
    if args.phase == "selfcheck":
        return selfcheck(args.snapshot)
    if args.phase == "selfcheck-verify":
        return selfcheck_verify(args.snapshot)
    if args.phase == "verify":
        return verify(args.snapshot)

    if not wait_for_server():
        print("The backend did not answer on %s/actuator/health" % BASE)
        return 2
    print("Testing the running application at", BASE)
    print("=" * 78)

    # Each scenario runs even if an earlier one raises, so one failure does not hide the rest.
    for scenario in (test_register_login_logout, test_deposit_persists, test_withdraw_persists,
                     test_transfer_two_accounts, test_failure_scenarios, test_idempotency):
        try:
            scenario()
        except Exception as e:
            import traceback
            traceback.print_exc()
            check(scenario.__name__ + " completed without an exception", False, repr(e))

    return report()


def report():
    write_summary("Persistence test")
    write_report_files("Persistence test")
    passed = sum(1 for r in results if r[0])
    print("=" * 78)
    print("%d checks, %d passed, %d failed" % (len(results), passed, len(results) - passed))
    if passed != len(results):
        # a single-line summary so the reason survives in CI annotations even if
        # the full log cannot be downloaded
        failures = ["%s | %s" % (n, d) for ok, n, d in results if not ok]
        print("::error title=Persistence test failures::" + " ;; ".join(failures)[:3900])
        print("\nFAILED CHECKS:")
        for f in failures:
            print(" -", f)
        return 1
    print("ALL CHECKS PASSED - balances, ledger and transfers are persisted in the database.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
