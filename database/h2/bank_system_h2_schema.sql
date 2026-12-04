-- =============================================================================
--  H2 schema ONLY (no sample data, no MERGE, no UPDATE).
--  Runs on EVERY start (spring.sql.init.mode=always) and is idempotent because of
--  CREATE TABLE IF NOT EXISTS / CREATE INDEX IF NOT EXISTS.
--
--  It deliberately never writes to a table that already exists: that is what makes
--  balances and ledger rows survive a backend restart.
--
--  The sample rows live in bank_system_h2_seed.sql, which run.sh / run.bat / the
--  Docker entrypoint execute ONCE, only when ./data/bank_system.mv.db does not exist.
-- =============================================================================

CREATE TABLE IF NOT EXISTS users (
  id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
  username              VARCHAR(100) NOT NULL UNIQUE,
  password_hash         VARCHAR(255) NOT NULL,
  full_name             VARCHAR(200) NOT NULL,
  email                 VARCHAR(255),
  role                  VARCHAR(10)  NOT NULL DEFAULT 'CUSTOMER',
  is_locked             BOOLEAN      DEFAULT FALSE,
  failed_login_attempts INT          DEFAULT 0,
  lock_until            TIMESTAMP,
  is_active             BOOLEAN      DEFAULT TRUE,
  created_at            TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
  updated_at            TIMESTAMP    DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS accounts (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  account_number VARCHAR(30) NOT NULL UNIQUE,
  user_id        BIGINT NOT NULL,
  balance        DECIMAL(15,2) NOT NULL DEFAULT 0.00,
  currency       VARCHAR(3) DEFAULT 'EGP',
  is_active      BOOLEAN DEFAULT TRUE,
  created_at     TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  updated_at     TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_accounts_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS transactions (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  account_id     BIGINT NOT NULL,
  amount         DECIMAL(15,2) NOT NULL,
  type           VARCHAR(20) NOT NULL,
  status         VARCHAR(10) DEFAULT 'PENDING',
  description    VARCHAR(500),
  reference_id   BIGINT,
  failure_reason VARCHAR(500),
  created_at     TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  created_by     BIGINT NOT NULL,
  ip_address     VARCHAR(45),
  CONSTRAINT fk_tx_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
  CONSTRAINT fk_tx_user    FOREIGN KEY (created_by) REFERENCES users (id)    ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS audit_log (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  transaction_id BIGINT,
  action         VARCHAR(50) NOT NULL,
  old_values     CLOB,
  new_values     CLOB,
  performed_by   BIGINT NOT NULL,
  performed_at   TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  ip_address     VARCHAR(45),
  CONSTRAINT fk_audit_tx   FOREIGN KEY (transaction_id) REFERENCES transactions (id) ON DELETE SET NULL,
  CONSTRAINT fk_audit_user FOREIGN KEY (performed_by)   REFERENCES users (id)        ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS fraud_flags (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  transaction_id   BIGINT NOT NULL,
  threshold_amount DECIMAL(15,2) NOT NULL,
  is_reviewed      BOOLEAN DEFAULT FALSE,
  reviewed_by      BIGINT,
  reviewed_at      TIMESTAMP,
  notes            CLOB,
  created_at       TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_flag_tx   FOREIGN KEY (transaction_id) REFERENCES transactions (id) ON DELETE CASCADE,
  CONSTRAINT fk_flag_user FOREIGN KEY (reviewed_by)    REFERENCES users (id)        ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS daily_reports (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY,
  report_date       DATE NOT NULL,
  total_deposits    DECIMAL(15,2) DEFAULT 0.00,
  total_withdrawals DECIMAL(15,2) DEFAULT 0.00,
  total_transfers   DECIMAL(15,2) DEFAULT 0.00,
  transaction_count INT DEFAULT 0,
  generated_by      BIGINT,
  generated_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  report_data       CLOB,
  CONSTRAINT fk_report_user FOREIGN KEY (generated_by) REFERENCES users (id) ON DELETE SET NULL
);

-- Lookups used by the app (the MySQL dump has the same indexes).
CREATE INDEX IF NOT EXISTS idx_accounts_number     ON accounts (account_number);
CREATE INDEX IF NOT EXISTS idx_accounts_user       ON accounts (user_id);
CREATE INDEX IF NOT EXISTS idx_tx_account          ON transactions (account_id);
CREATE INDEX IF NOT EXISTS idx_tx_created_at       ON transactions (created_at);
CREATE INDEX IF NOT EXISTS idx_tx_status           ON transactions (status);
CREATE INDEX IF NOT EXISTS idx_audit_transaction   ON audit_log (transaction_id);
CREATE INDEX IF NOT EXISTS idx_report_date         ON daily_reports (report_date);
-- Note: MySQL's schema has "ON UPDATE CURRENT_TIMESTAMP" on accounts.updated_at / users.updated_at.
-- H2 has no equivalent clause, so on the H2 fallback profile those two audit timestamps simply keep
-- their insert value. Nothing in the application reads them, and it has no effect on balances,
-- ledger rows or any behaviour tested here. Documented rather than emulated with a trigger.
