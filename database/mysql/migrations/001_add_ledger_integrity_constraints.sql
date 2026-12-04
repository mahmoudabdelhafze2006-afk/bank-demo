-- =============================================================================
--  Migration 001 - OPTIONAL, additive, non-destructive, reversible.
--
--  The application enforces all of this in code already (guarded UPDATE, no
--  update/delete endpoints). This migration repeats it as a database guarantee
--  for direct SQL clients:
--     * accounts.balance can never go negative
--     * transactions.amount is always positive
--     * audit_log cannot be edited or deleted
--     * transactions cannot be deleted, and the ONLY update allowed is linking
--       the two legs of a transfer (reference_id NULL -> value), which the app does
--
--  Nothing is dropped, renamed or rewritten. Existing rows stay untouched.
--  Not required for the application to run.
--
--  Apply:     mysql -u root -p bank_system < database/mysql/migrations/001_add_ledger_integrity_constraints.sql
--  Roll back: database/mysql/migrations/001_add_ledger_integrity_constraints_rollback.sql
--
--  WARNING: the triggers block DELETEs, which also blocks "reset the data" scripts.
--  Roll them back first if you ever want to reload the sample dump.
-- =============================================================================
USE bank_system;

-- NFR-11 / US-04: balance can never be negative, amounts are always positive
ALTER TABLE accounts     ADD CONSTRAINT chk_accounts_balance_nonneg CHECK (balance >= 0);
ALTER TABLE transactions ADD CONSTRAINT chk_transactions_amount_pos CHECK (amount > 0);

-- NFR-10: audit log cannot be edited or deleted by any role (including direct SQL users)
DELIMITER $$
CREATE TRIGGER trg_audit_log_no_update BEFORE UPDATE ON audit_log
FOR EACH ROW BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is immutable (NFR-10)';
END$$
CREATE TRIGGER trg_audit_log_no_delete BEFORE DELETE ON audit_log
FOR EACH ROW BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is immutable (NFR-10)';
END$$

-- NFR-10 / FR-07: transactions are append-only. The single allowed update is linking the two
-- legs of a transfer once (reference_id NULL -> value), which the application does.
CREATE TRIGGER trg_transactions_no_delete BEFORE DELETE ON transactions
FOR EACH ROW BEGIN
  SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'transactions are immutable (NFR-10)';
END$$
CREATE TRIGGER trg_transactions_no_update BEFORE UPDATE ON transactions
FOR EACH ROW BEGIN
  IF NOT (OLD.reference_id IS NULL AND NEW.reference_id IS NOT NULL
          AND NEW.account_id = OLD.account_id AND NEW.amount = OLD.amount AND NEW.type = OLD.type
          AND NEW.status = OLD.status AND NEW.created_by = OLD.created_by) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'transactions are immutable (NFR-10)';
  END IF;
END$$
DELIMITER ;
