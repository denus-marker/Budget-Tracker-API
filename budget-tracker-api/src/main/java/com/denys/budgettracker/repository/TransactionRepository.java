package com.denys.budgettracker.repository;

import com.denys.budgettracker.model.Transaction;
import com.denys.budgettracker.model.TransactionType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transaction t where t.id = :id")
    Optional<Transaction> findByIdForWrite(@Param("id") Long id);

    @Query("""
            select t.type as type, sum(t.amount) as amount
            from Transaction t
            where t.date between :start and :end and t.type is not null and t.amount is not null
            group by t.type
            """)
    List<MonthlyTotal> sumByType(@Param("start") LocalDate start, @Param("end") LocalDate end);

    interface MonthlyTotal {
        TransactionType getType();
        BigDecimal getAmount();
    }
}
