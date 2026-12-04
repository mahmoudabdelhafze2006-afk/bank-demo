package com.example.bankdemo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * Logs, at startup, exactly WHICH database the application is talking to and what is stored in it.
 *
 * <p>This exists because "my transfer worked but the balance went back" is very often the app
 * running against a different database (or a different file) than the one the user inspects with
 * MySQL Workbench. With this line in the log there is no guessing:</p>
 *
 * <pre>
 * [db-check] url=jdbc:mysql://localhost:3306/bank_system ... | accounts=3 | balances: EGP-001-1234567890=5000.00, ...
 * </pre>
 *
 * It is strictly read-only (SELECT only) and never fails startup: if the check itself errors, the
 * error is logged and the application continues (the connection pool has its own validation).
 */
@Component
public class DatabaseSelfCheck implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DatabaseSelfCheck.class);

    private final DataSource dataSource;

    public DatabaseSelfCheck(DataSource dataSource) { this.dataSource = dataSource; }

    @Override
    public void run(ApplicationArguments args) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            String url = c.getMetaData().getURL();
            String product = c.getMetaData().getDatabaseProductName() + " " + c.getMetaData().getDatabaseProductVersion();
            log.info("[db-check] connected to: {} ({}) user={}", url, product, c.getMetaData().getUserName());
            log.info("[db-check] autoCommit={} isolation={} (every money operation runs in its own transaction)",
                    c.getAutoCommit(), isolationName(c.getTransactionIsolation()));

            long users = count(st, "select count(*) from users");
            long accounts = count(st, "select count(*) from accounts");
            long txs = count(st, "select count(*) from transactions");
            log.info("[db-check] rows: users={} accounts={} transactions={} (balances and ledger live here, not in the UI)", users, accounts, txs);

            try (ResultSet rs = st.executeQuery(
                    "select account_number, balance from accounts order by id")) {
                StringBuilder sb = new StringBuilder();
                while (rs.next()) {
                    BigDecimal b = rs.getBigDecimal(2);
                    sb.append(sb.length() == 0 ? "" : ", ")
                      .append(rs.getString(1)).append('=').append(b == null ? "?" : b.toPlainString());
                }
                log.info("[db-check] current balances: {}", sb.length() == 0 ? "(no accounts yet)" : sb);
            }
        } catch (Exception e) {
            log.warn("[db-check] could not read the database metadata (the app will still start): {}", e.toString());
        }
    }

    private static long count(Statement st, String sql) {
        try (ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private static String isolationName(int level) {
        switch (level) {
            case Connection.TRANSACTION_READ_UNCOMMITTED: return "READ_UNCOMMITTED";
            case Connection.TRANSACTION_READ_COMMITTED: return "READ_COMMITTED";
            case Connection.TRANSACTION_REPEATABLE_READ: return "REPEATABLE_READ";
            case Connection.TRANSACTION_SERIALIZABLE: return "SERIALIZABLE";
            default: return "level " + level;
        }
    }
}
