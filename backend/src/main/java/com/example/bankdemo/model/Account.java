package com.example.bankdemo.model;

import javax.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * One row of the {@code accounts} table.
 *
 * <p>This entity is the ONLY source of truth for a balance: it is loaded from the database inside
 * a transaction with a row lock, changed, and written back with an UPDATE. Nothing in the browser
 * and no field in a service ever holds a balance that did not come from this row.</p>
 */
@Entity
@Table(name = "accounts")
public class Account {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(name = "account_number", nullable = false, length = 30)
    public String accountNumber;
    @Column(name = "user_id", nullable = false)
    public Long userId;
    @Column(name = "balance", nullable = false, precision = 15, scale = 2)
    public BigDecimal balance = BigDecimal.ZERO;
    @Column(name = "currency", length = 3)
    public String currency = "EGP";
    @Column(name = "is_active")
    public Boolean active = true;

    // Read-only in JPA, on purpose: the database owns the timestamps.
    //  * MySQL:   created_at/updated_at have DEFAULT/ON UPDATE CURRENT_TIMESTAMP in the schema.
    //  * H2:      database/h2/bank_system_h2_schema.sql installs an equivalent trigger.
    // Keeping them out of the INSERT/UPDATE avoids fighting the DB and keeps ddl-auto=validate strict.
    @Column(name = "created_at", insertable = false, updatable = false)
    public LocalDateTime createdAt;
    @Column(name = "updated_at", insertable = false, updatable = false)
    public LocalDateTime updatedAt;
}
