package com.example.bankdemo.repo;

import com.example.bankdemo.model.Account;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import javax.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface AccountRepository extends JpaRepository<Account, Long> {
    Optional<Account> findByAccountNumber(String accountNumber);
    List<Account> findByUserIdOrderById(Long userId);

    /**
     * Row lock (SELECT ... FOR UPDATE) so concurrent deposits/withdrawals/transfers on the SAME
     * account serialise instead of reading the same old balance and overwriting each other.
     * Always called inside a transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.accountNumber = :n")
    Optional<Account> lockByAccountNumber(@Param("n") String number);

    /**
     * Atomic, database-side balance update (the fix for the lost-update class of bugs):
     *   UPDATE accounts SET balance = balance + :delta WHERE id = :id AND balance + :delta >= 0
     * The comparison happens in the database on the CURRENT row value, so two concurrent requests
     * can never both "see" the old balance. Returns 1 when the row was updated, 0 when the guard
     * failed (which means "insufficient funds" for a debit). JPQL only, so it works on MySQL and H2.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Account a set a.balance = a.balance + :delta " +
           "where a.id = :id and a.balance + :delta >= 0")
    int applyDelta(@Param("id") Long id, @Param("delta") BigDecimal delta);

    /*
     * WHY THIS QUERY EXISTS (the actual bug fix)
     * ------------------------------------------
     * This is the only statement in the whole application that changes a balance. It reads and
     * writes the row inside the database engine, so:
     *   - concurrent requests serialise on the row instead of overwriting each other,
     *   - the "balance >= 0" guard is evaluated against the current committed value,
     *   - a 0-row result means "not enough money" and the caller rolls the transaction back.
     * An earlier version did `account.balance = account.balance.add(x); save();`, which is a
     * read-modify-write in Java and can lose updates. It also committed a failed withdrawal
     * because the service method was annotated `noRollbackFor = ApiException.class`.
     *
     * SQL equivalent: UPDATE accounts SET balance = balance + :delta
     *                 WHERE id = :id AND balance + :delta >= 0
     * It is written in JPQL (not native SQL) so it behaves identically on MySQL 8 and H2.
     */
}
