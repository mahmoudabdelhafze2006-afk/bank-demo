package com.example.bankdemo.web;

import com.example.bankdemo.model.*;
import com.example.bankdemo.service.LedgerService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {
    private final LedgerService ledger;
    public TransactionController(LedgerService l) { this.ledger = l; }

    public static class MoneyRequest {
        @NotBlank @Size(max = 30) public String accountNumber;
        @NotNull public BigDecimal amount;
        @Size(max = 200) public String description;
    }

    public static class TransferRequest {
        @NotBlank @Size(max = 30) public String fromAccountNumber;
        @NotBlank @Size(max = 30) public String toAccountNumber;
        @NotNull public BigDecimal amount;
        @Size(max = 200) public String description;
    }

    /**
     * A deposit is committed before this method returns, so the balance in the response is the
     * balance in MySQL. The optional {@code Idempotency-Key} header makes a retried request safe.
     */
    @PostMapping("/deposit")
    @Roles({Role.CUSTOMER, Role.TELLER})
    public Map<String, Object> deposit(@RequestAttribute("user") User u, @Valid @RequestBody MoneyRequest r,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, HttpServletRequest req) {
        Transaction t = ledger.deposit(u, r.accountNumber, r.amount, r.description, req.getRemoteAddr(), key);
        return result(t, r.accountNumber.trim());
    }

    @PostMapping("/withdraw")
    @Roles({Role.CUSTOMER, Role.TELLER})
    public Map<String, Object> withdraw(@RequestAttribute("user") User u, @Valid @RequestBody MoneyRequest r,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, HttpServletRequest req) {
        try {
            Transaction t = ledger.withdraw(u, r.accountNumber, r.amount, r.description, req.getRemoteAddr(), key);
            return result(t, r.accountNumber.trim());
        } catch (LedgerService.InsufficientFunds e) {
            // The balance transaction was rolled back by Spring. Record the attempt in its own
            // transaction so the history shows it while the balance provably stays where it was.
            ledger.recordFailedWithdrawal(e.accountId, e.amount, e.description, u, req.getRemoteAddr(), "Insufficient funds");
            throw com.example.bankdemo.service.ApiException.bad("Insufficient funds");
        }
    }

    @PostMapping("/transfer")
    @Roles({Role.CUSTOMER, Role.TELLER})
    public Map<String, Object> transfer(@RequestAttribute("user") User u, @Valid @RequestBody TransferRequest r,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, HttpServletRequest req) {
        return ledger.transfer(u, r.fromAccountNumber, r.toAccountNumber, r.amount, r.description, req.getRemoteAddr(), key);
    }

    /** Auditor / manager read-only view of every transaction (US-11). */
    @GetMapping
    @Roles({Role.AUDITOR, Role.MANAGER, Role.ADMIN})
    public List<Map<String, Object>> all(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ledger.allTransactions(from, to);
    }

    private Map<String, Object> result(Transaction t, String number) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("transaction", LedgerService.view(t, number));
        return m;
    }
}
