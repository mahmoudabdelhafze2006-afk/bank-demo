package com.example.bankdemo.model;

import javax.persistence.*;
import java.time.LocalDateTime;

/**
 * Append-only: the application exposes no update or delete for this entity.
 *
 * <p>The two *_values columns are declared as {@code json} in the shipped MySQL schema
 * (database/mysql/bank_system_sample.sql). {@code columnDefinition} must therefore say
 * "json": with "longtext" Hibernate's ddl-auto=validate refuses to start against MySQL and
 * the whole application cannot run. The column is still read and written as a plain String,
 * so no JSON library or schema change is involved.</p>
 */
@Entity
@Table(name = "audit_log")
public class AuditLog {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(name = "transaction_id")
    public Long transactionId;
    @Column(name = "action", nullable = false, length = 50)
    public String action;
    @Column(name = "old_values", columnDefinition = "json")
    public String oldValues;
    @Column(name = "new_values", columnDefinition = "json")
    public String newValues;
    @Column(name = "performed_by", nullable = false)
    public Long performedBy;
    @Column(name = "performed_at")
    public LocalDateTime performedAt;
    @Column(name = "ip_address", length = 45)
    public String ipAddress;
}
