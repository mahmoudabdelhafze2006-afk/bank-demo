package com.example.bankdemo.service;

import com.example.bankdemo.model.*;
import com.example.bankdemo.repo.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Every balance movement in the system goes through this class.
 *
 * <h2>How persistence is guaranteed (this is the fix for "balance comes back after login")</h2>
 * <ol>
 *   <li><b>One database transaction per operation.</b> {@code @Transactional} wraps the balance
 *       UPDATE, the ledger insert(s), the audit rows and the fraud flag. If anything throws, the
 *       whole unit is rolled back by Spring/the JDBC driver - there is no code path that saves a
 *       balance without its ledger row, or the two legs of a transfer separately.</li>
 *   <li><b>The row lock.</b> The account is re-read with {@code SELECT ... FOR UPDATE}
 *       ({@link AccountRepository#lockByAccountNumber}) inside the transaction, so concurrent
 *       requests on the same account are serialised by MySQL/H2, not by the application.</li>
 *   <li><b>The atomic guard.</b> The debit is a single {@code UPDATE ... WHERE balance + delta >= 0}
 *       ({@link AccountRepository#applyDelta}). If 0 rows change, the balance was not enough and the
 *       transaction is rolled back - a negative balance is impossible, even under concurrency.</li>
 *   <li><b>Commit before the HTTP response.</b> The interceptor/service boundary commits when the
 *       method returns, i.e. before the controller serialises the JSON, so a "success" shown in the
 *       browser means the row is already committed in MySQL.</li>
 *   <li><b>Reads always come from the DB.</b> {@link #accountForRead} and the balance returned to the
 *       client are loaded fresh; no balance is cached in a session, a static field or the frontend.</li>
 * </ol>
 */
@Service
public class LedgerService {
    private static final Pattern ACC = Pattern.compile("^[A-Za-z0-9-]{5,30}$");
    private static final Pattern REQUEST_ID = Pattern.compile("^[A-Za-z0-9_.:-]{8,80}$");
    private static final BigDecimal MAX = new BigDecimal("9999999999999.99");
    /** How far back an identical retry-safe request is looked up (see bank.idempotency.window-seconds). */
    @Value("${bank.idempotency.window-seconds:60}") private long dedupeWindowSeconds;

    private final AccountRepository accounts;
    private final TransactionRepository txs;
    private final AuditLogRepository audit;
    private final FraudFlagRepository flags;

    @Value("${bank.fraud.threshold:1000.00}") private BigDecimal fraudThreshold;
    @Value("${bank.testing.fail-transfer-after-debit:false}") private boolean failAfterDebit;

    public LedgerService(AccountRepository a, TransactionRepository t, AuditLogRepository l, FraudFlagRepository f) {
        this.accounts = a; this.txs = t; this.audit = l; this.flags = f;
    }

    static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC).withNano(0); }

    static String cleanNumber(String n) {
        if (n == null || !ACC.matcher(n.trim()).matches()) throw ApiException.bad("Invalid account number format");
        return n.trim();
    }

    static BigDecimal cleanAmount(BigDecimal a) {
        if (a == null) throw ApiException.bad("Amount is required");
        if (a.signum() <= 0) throw ApiException.bad("Amount must be greater than 0");
        if (a.scale() > 2 && a.stripTrailingZeros().scale() > 2) throw ApiException.bad("Amount can have at most 2 decimal places");
        if (a.compareTo(MAX) > 0) throw ApiException.bad("Amount is too large");
        return a.setScale(2);
    }

    static String cleanDesc(String d, String dflt) {
        if (d == null || d.trim().isEmpty()) return dflt;
        d = d.trim();
        if (d.length() > 200) throw ApiException.bad("Description is too long (max 200 characters)");
        return d;
    }

    /**
     * Optional client Idempotency-Key header. When present the client is telling us "this request is
     * safe to retry": an identical COMPLETED transaction for the same account/amount/description
     * inside the configured window is returned instead of being executed twice. No schema change.
     */
    static String cleanRequestId(String r) {
        if (r == null || r.trim().isEmpty()) return null;
        r = r.trim();
        if (!REQUEST_ID.matcher(r).matches()) throw ApiException.bad("Idempotency-Key must be 8-80 characters: letters, digits, _ . : -");
        return r;
    }

    /** Customers may only touch their own accounts; tellers may act on any account. */
    private void checkAccess(User actor, Account a, boolean forMoneyMovement) {
        if (actor.role == Role.CUSTOMER) {
            if (!a.userId.equals(actor.id)) throw ApiException.forbidden("You can only use your own accounts");
        } else if (actor.role != Role.TELLER && (forMoneyMovement || actor.role == null)) {
            throw ApiException.forbidden("Your role cannot do this");
        }
    }

    /** Always reads the CURRENT row from the database - never a cached or session value. */
    public Account accountForRead(User actor, String number) {
        Account a = accounts.findByAccountNumber(cleanNumber(number)).orElseThrow(() -> ApiException.notFound("Account not found"));
        if (actor.role == Role.CUSTOMER && !a.userId.equals(actor.id)) throw ApiException.forbidden("You can only view your own accounts");
        return a;
    }

    // ------------------------------------------------------------------ deposit
    /**
     * Credits the account and writes the DEPOSIT ledger row in one transaction. Both commit or
     * neither does: the balance UPDATE and the INSERT share the transaction, so a failed insert
     * (for example a database error while writing the ledger) also reverts the balance.
     */
    @Transactional
    public Transaction deposit(User actor, String number, BigDecimal amount, String desc, String ip, String requestId) {
        BigDecimal amt = cleanAmount(amount);
        String rid = cleanRequestId(requestId);
        Account a = lockForUpdate(number);
        checkAccess(actor, a, true);
        requireActive(a);

        String text = cleanDesc(desc, "Deposit");
        if (rid != null) {
            Transaction already = findRetry(a, TxType.DEPOSIT, amt, text, actor);
            if (already != null) return already;             // replay: return the committed row, move nothing
        }
        if (!adjustBalance(amt, a)) {                        // balance = balance + amt
            throw new IllegalStateException("Account row disappeared while crediting; nothing was saved.");
        }
        return record(a, amt, TxType.DEPOSIT, text, actor, ip, null);
    }

    // ----------------------------------------------------------------- withdraw
    /**
     * Debits the account with a single guarded UPDATE. When the guard fails the transaction is
     * rolled back and a separate REQUIRES_NEW transaction records the FAILED ledger row, so the
     * history keeps the attempt while the balance provably does not move.
     */
    @Transactional
    public Transaction withdraw(User actor, String number, BigDecimal amount, String desc, String ip, String requestId) {
        BigDecimal amt = cleanAmount(amount);
        String rid = cleanRequestId(requestId);
        Account a = lockForUpdate(number);
        checkAccess(actor, a, true);
        requireActive(a);

        String text = cleanDesc(desc, "Withdrawal");
        if (rid != null) {
            Transaction already = findRetry(a, TxType.WITHDRAW, amt, text, actor);
            if (already != null) return already;
        }
        if (!adjustBalance(amt.negate(), a)) {               // 0 rows -> not enough money
            throw new InsufficientFunds(a.id, amt, "Insufficient funds", text);
        }
        return record(a, amt, TxType.WITHDRAW, text, actor, ip, null);
    }

    // ----------------------------------------------------------------- transfer
    /**
     * Moves money between two accounts in ONE database transaction.
     *
     * <pre>
     * BEGIN
     *   SELECT ... FOR UPDATE on both rows (fixed order by account number -> no deadlock)
     *   UPDATE src SET balance = balance - amt WHERE balance - amt >= 0   (0 rows = insufficient)
     *   UPDATE dst SET balance = balance + amt
     *   INSERT TRANSFER_OUT + TRANSFER_IN (+ 2 audit rows, + fraud flag) via JPA
     * COMMIT      -- any exception above => ROLLBACK, both balances and both rows disappear
     * </pre>
     */
    @Transactional
    public Map<String, Object> transfer(User actor, String from, String to, BigDecimal amount, String desc, String ip, String requestId) {
        BigDecimal amt = cleanAmount(amount);
        String f = cleanNumber(from), t = cleanNumber(to);
        String rid = cleanRequestId(requestId);
        if (f.equalsIgnoreCase(t)) throw ApiException.bad("Cannot transfer to the same account");

        // Lock in a fixed order (by account number) to avoid deadlocks between opposite transfers.
        Account first, second;
        if (f.compareTo(t) < 0) {
            first = accounts.lockByAccountNumber(f).orElseThrow(() -> ApiException.notFound("Source account not found"));
            second = accounts.lockByAccountNumber(t).orElse(null);
        } else {
            second = accounts.lockByAccountNumber(t).orElse(null);
            first = accounts.lockByAccountNumber(f).orElseThrow(() -> ApiException.notFound("Source account not found"));
        }
        // "first" is always the account with the smaller number, whichever leg it belongs to.
        Account src = first.accountNumber.equals(f) ? first : second;
        Account dst = first.accountNumber.equals(f) ? second : first;
        checkAccess(actor, src, true);
        if (dst == null) throw ApiException.bad("Invalid recipient account");
        requireActive(src); requireActive(dst);
        if (!Objects.equals(src.currency, dst.currency)) throw ApiException.bad("Currency mismatch");

        String note = cleanDesc(desc, null);
        String outText = "Transfer to " + dst.accountNumber + (note == null ? "" : ": " + note);
        if (rid != null) {
            Transaction already = findRetry(src, TxType.TRANSFER_OUT, amt, outText, actor);
            if (already != null) return transferResult(already, src, dst);
        }

        if (!adjustBalance(amt.negate(), src)) throw new InsufficientFunds(src.id, amt, "Insufficient funds", outText);
        if (failAfterDebit) throw new IllegalStateException("Injected failure after debit (bank.testing.fail-transfer-after-debit=true)");
        if (!adjustBalance(amt, dst)) throw new IllegalStateException("Recipient account disappeared; the transfer was rolled back.");

        Transaction out = record(src, amt, TxType.TRANSFER_OUT, outText, actor, ip, null);
        Transaction in = record(dst, amt, TxType.TRANSFER_IN, "Transfer from " + src.accountNumber + (note == null ? "" : ": " + note), actor, ip, out.id);
        // Link both legs (the single allowed UPDATE on the ledger; see migration 001).
        out.referenceId = in.id;
        txs.save(out);

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("debit", view(out, src.accountNumber));
        r.put("credit", view(in, dst.accountNumber));
        r.put("sourceBalance", reload(src));
        return r;
    }

    private Map<String, Object> transferResult(Transaction out, Account src, Account dst) {
        Transaction in = out.referenceId == null ? null : txs.findById(out.referenceId).orElse(null);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("debit", view(out, src.accountNumber));
        if (in != null) r.put("credit", view(in, dst.accountNumber));
        r.put("sourceBalance", reload(src));
        return r;
    }

    // --------------------------------------------------------------- internals
    /** Load the account with SELECT ... FOR UPDATE (inside the caller's transaction). */
    private Account lockForUpdate(String number) {
        return accounts.lockByAccountNumber(cleanNumber(number)).orElseThrow(() -> ApiException.notFound("Account not found"));
    }

    private static void requireActive(Account a) {
        if (!Boolean.TRUE.equals(a.active)) throw ApiException.bad("Account is not active");
    }

    /**
     * The only place a balance changes. One statement, evaluated by the database:
     * {@code UPDATE accounts SET balance = balance + :delta WHERE id = :id AND balance + :delta >= 0}.
     * @return false when the database refused (would go negative / row gone) - caller rolls back.
     */
    private boolean adjustBalance(BigDecimal delta, Account a) {
        return accounts.applyDelta(a.id, delta) == 1;
    }

    /** Looks for an identical transaction committed inside the dedupe window (see cleanRequestId). */
    private Transaction findRetry(Account a, TxType type, BigDecimal amt, String desc, User actor) {
        List<Transaction> recent = txs.findRecentDuplicates(a.id, type, actor.id, amt, desc,
                now().minusSeconds(dedupeWindowSeconds), PageRequest.of(0, 1));
        return recent.isEmpty() ? null : recent.get(0);
    }

    /** Re-read the committed balance from the database for the response (not the in-memory copy). */
    private BigDecimal reload(Account a) {
        return accounts.findById(a.id).map(x -> x.balance).orElse(a.balance);
    }

    /** Insert the ledger row, its audit row and (if large enough) the fraud flag - same transaction. */
    private Transaction record(Account a, BigDecimal amt, TxType type, String desc, User actor, String ip, Long ref) {
        Transaction t = new Transaction();
        t.accountId = a.id; t.amount = amt; t.type = type; t.status = TxStatus.COMPLETED;
        t.description = desc; t.referenceId = ref; t.createdAt = now(); t.createdBy = actor.id;
        t.ipAddress = ip;
        t = txs.save(t);
        writeAudit(t, actor, ip);
        // FR-12: flag transactions at or above the configurable limit (the seed flag is for exactly 1000.00).
        if (type != TxType.TRANSFER_IN && amt.compareTo(fraudThreshold) >= 0) {
            FraudFlag ff = new FraudFlag();
            ff.transactionId = t.id; ff.thresholdAmount = fraudThreshold; ff.createdAt = now();
            flags.save(ff);
        }
        return t;
    }

    /** One audit_log row per ledger entry (FR-07, US-11, NFR-10: append only). */
    private void writeAudit(Transaction t, User actor, String ip) {
        AuditLog l = new AuditLog();
        l.transactionId = t.id;
        l.action = "INSERT";
        l.performedBy = actor.id;
        l.performedAt = now();
        l.ipAddress = ip;
        l.newValues = "{\"type\": \"" + t.type + "\", \"amount\":" + t.amount.toPlainString()
                + ", \"account_id\": " + t.accountId + ", \"status\": \"" + t.status + "\"}";
        audit.save(l);
    }

    /**
     * Records the FAILED withdrawal row for an insufficient-funds attempt. Deliberately NOT part of
     * the caller's transaction: the caller's transaction is rolled back (no money moved), while this
     * row must survive. Runs in its own transaction after that rollback.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailedWithdrawal(Long accountId, BigDecimal amount, String desc, User actor, String ip, String reason) {
        Transaction f = new Transaction();
        f.accountId = accountId; f.amount = amount; f.type = TxType.WITHDRAW; f.status = TxStatus.FAILED;
        f.description = desc == null ? "Withdrawal" : desc; f.failureReason = reason;
        f.createdAt = now(); f.createdBy = actor.id; f.ipAddress = ip;
        txs.save(f);
    }

    /**
     * Marker exception thrown inside {@link #withdraw} when the guarded UPDATE changed 0 rows.
     * It extends RuntimeException so Spring rolls the transaction back (markRollbackOnly), which is
     * the correct behaviour: nothing was debited, so nothing must be committed.
     */
    public static class InsufficientFunds extends RuntimeException {
        public final Long accountId;
        public final BigDecimal amount;
        public final String description;
        public InsufficientFunds(Long accountId, BigDecimal amount, String message, String description) {
            super(message);
            this.accountId = accountId;
            this.amount = amount;
            this.description = description;
        }
    }

    // ------------------------------------------------------------------- reads
    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(User actor, String number, LocalDate from, LocalDate to) {
        Account a = accountForRead(actor, number);
        if (from != null && to != null && to.isBefore(from)) throw ApiException.bad("'to' date is before 'from' date");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Transaction t : txs.history(a.id, start(from), to == null ? null : to.plusDays(1).atStartOfDay(), PageRequest.of(0, 500))) {
            out.add(view(t, a.accountNumber));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> allTransactions(LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) throw ApiException.bad("'to' date is before 'from' date");
        Map<Long, String> numbers = new HashMap<>();
        for (Account a : accounts.findAll()) numbers.put(a.id, a.accountNumber);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Transaction t : txs.all(start(from), to == null ? null : to.plusDays(1).atStartOfDay(), PageRequest.of(0, 500))) {
            out.add(view(t, numbers.get(t.accountId)));
        }
        return out;
    }

    private static LocalDateTime start(LocalDate d) { return d == null ? null : d.atStartOfDay(); }

    public static Map<String, Object> view(Transaction t, String accountNumber) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.id);
        m.put("type", t.type);
        m.put("status", t.status);
        m.put("amount", t.amount);
        m.put("accountNumber", accountNumber);
        m.put("description", t.description);
        m.put("referenceId", t.referenceId);
        m.put("createdAt", t.createdAt == null ? null : t.createdAt.toString() + "Z");
        m.put("createdBy", t.createdBy);
        return m;
    }

    public static Map<String, Object> view(Account a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.id);
        m.put("accountNumber", a.accountNumber);
        m.put("balance", a.balance);
        m.put("currency", a.currency);
        m.put("active", a.active);
        m.put("userId", a.userId);
        return m;
    }
}
