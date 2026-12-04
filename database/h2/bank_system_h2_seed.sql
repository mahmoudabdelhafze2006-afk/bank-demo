-- =============================================================================
--  H2 SAMPLE DATA - run ONCE on a brand new database.
--
--  This file contains ONLY INSERT/MERGE statements; it is NOT loaded on every
--  start (that was the cause of balances resetting to the sample values after a
--  restart). run.sh / run.bat / Docker entrypoint apply it only when the H2 file
--  does not exist yet. For MySQL, use database/mysql/bank_system_sample.sql.
--
--  Password for all five sample users: Demo@1234
-- =============================================================================

MERGE INTO users (id, username, password_hash, full_name, email, role, is_locked, failed_login_attempts, lock_until, is_active) KEY (id) VALUES
 (1,'customer1','$2a$10$b24cg2.cJjqCf.raVOnwRewwJvFYp8Ekx8.PW1fzY2ixtzwF.8gfu','Ahmed Mohamed','ahmed@example.com','CUSTOMER',FALSE,0,NULL,TRUE),
 (2,'teller1', '$2a$10$b24cg2.cJjqCf.raVOnwRewwJvFYp8Ekx8.PW1fzY2ixtzwF.8gfu','Omar Ali','omar@example.com','TELLER',FALSE,0,NULL,TRUE),
 (3,'manager1','$2a$10$b24cg2.cJjqCf.raVOnwRewwJvFYp8Ekx8.PW1fzY2ixtzwF.8gfu','Fatima Hassan','fatima@example.com','MANAGER',FALSE,0,NULL,TRUE),
 (4,'admin1',  '$2a$10$b24cg2.cJjqCf.raVOnwRewwJvFYp8Ekx8.PW1fzY2ixtzwF.8gfu','System Administrator','admin@example.com','ADMIN',FALSE,0,NULL,TRUE),
 (5,'auditor1','$2a$10$b24cg2.cJjqCf.raVOnwRewwJvFYp8Ekx8.PW1fzY2ixtzwF.8gfu','Compliance Officer','auditor@example.com','AUDITOR',FALSE,0,NULL,TRUE);

MERGE INTO accounts (id, account_number, user_id, balance, currency, is_active) KEY (id) VALUES
 (1,'EGP-001-1234567890',1,5000.00,'EGP',TRUE),
 (2,'EGP-002-0987654321',1,3000.00,'EGP',TRUE),
 (3,'EGP-003-5555555555',2,10000.00,'EGP',TRUE);

MERGE INTO transactions (id, account_id, amount, type, status, description, reference_id, failure_reason, created_at, created_by, ip_address) KEY (id) VALUES
 (1,1,1000.00,'DEPOSIT','COMPLETED','Initial deposit',NULL,NULL,TIMESTAMP '2026-11-18 00:19:40',1,'127.0.0.1'),
 (2,1,500.00,'WITHDRAW','COMPLETED','Cash withdrawal',NULL,NULL,TIMESTAMP '2026-11-18 00:19:40',1,'127.0.0.1'),
 (3,1,200.00,'TRANSFER_OUT','COMPLETED','Transfer to EGP-002-0987654321',NULL,NULL,TIMESTAMP '2026-11-18 00:19:40',1,'127.0.0.1'),
 (4,2,200.00,'TRANSFER_IN','COMPLETED','Transfer from EGP-001-1234567890',3,NULL,TIMESTAMP '2026-11-18 00:19:40',1,'127.0.0.1'),
 (5,1,10000.00,'WITHDRAW','FAILED','Attempted large withdrawal',NULL,'Insufficient funds. Available: 5500.00, Requested: 10000.00',TIMESTAMP '2026-11-18 00:19:40',1,'127.0.0.1');

MERGE INTO audit_log (id, transaction_id, action, old_values, new_values, performed_by, performed_at, ip_address) KEY (id) VALUES
 (1,1,'INSERT',NULL,'{"type": "DEPOSIT", "amount": 1000.0, "account_id": 1}',1,TIMESTAMP '2026-11-18 00:19:40','127.0.0.1'),
 (2,2,'INSERT',NULL,'{"type": "WITHDRAW", "amount": 500.0, "account_id": 1}',1,TIMESTAMP '2026-11-18 00:19:40','127.0.0.1');

MERGE INTO fraud_flags (id, transaction_id, threshold_amount, is_reviewed, reviewed_by, reviewed_at, notes, created_at) KEY (id) VALUES
 (1,1,1000.00,FALSE,NULL,NULL,NULL,TIMESTAMP '2026-11-18 00:19:40');

MERGE INTO daily_reports (id, report_date, total_deposits, total_withdrawals, total_transfers, transaction_count, generated_by, generated_at, report_data) KEY (id) VALUES
 (1,DATE '2026-11-18',1000.00,500.00,200.00,4,3,TIMESTAMP '2026-11-18 00:19:40',NULL);
