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
}
