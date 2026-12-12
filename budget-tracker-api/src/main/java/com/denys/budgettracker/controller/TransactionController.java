package com.denys.budgettracker.controller;

import com.denys.budgettracker.dto.MonthlyComparison;
import com.denys.budgettracker.dto.MonthlySummary;
import com.denys.budgettracker.dto.TransactionRequest;
import com.denys.budgettracker.dto.TransactionResponse;
import com.denys.budgettracker.service.TransactionService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.YearMonth;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {
    private final TransactionService service;
    private final Executor transactionExecutor;

    public TransactionController(TransactionService service,
                                 @Qualifier("transactionExecutor") Executor transactionExecutor) {
        this.service = service;
        this.transactionExecutor = transactionExecutor;
    }

    @GetMapping
    public CompletableFuture<List<TransactionResponse>> getTransactions() {
        return CompletableFuture.supplyAsync(service::getAllTransactions, transactionExecutor);
    }

    @GetMapping("/{id}")
    public CompletableFuture<TransactionResponse> getTransactionById(@PathVariable Long id) {
        return CompletableFuture.supplyAsync(() -> service.getTransactionById(id), transactionExecutor);
    }

    @PostMapping
    public CompletableFuture<TransactionResponse> createTransaction(@Valid @RequestBody TransactionRequest request) {
        return CompletableFuture.supplyAsync(() -> service.createTransaction(request), transactionExecutor);
    }

    @DeleteMapping("/{id}")
    public CompletableFuture<Void> deleteTransaction(@PathVariable Long id) {
        return CompletableFuture.runAsync(() -> service.deleteTransaction(id), transactionExecutor);
    }

    @PutMapping("/{id}")
    public CompletableFuture<TransactionResponse> updateTransaction(
            @PathVariable Long id,
            @Valid @RequestBody TransactionRequest request
    ) {
        return CompletableFuture.supplyAsync(() -> service.updateTransaction(id, request), transactionExecutor);
    }

    @GetMapping("/monthly-comparison")
    public CompletableFuture<MonthlyComparison> compareMonths(
            @RequestParam @DateTimeFormat(pattern = "uuuu-MM") YearMonth month,
            @RequestParam @DateTimeFormat(pattern = "uuuu-MM") YearMonth compareTo
    ) {
        CompletableFuture<MonthlySummary> first =
                CompletableFuture.supplyAsync(() -> service.getMonthlySummary(month), transactionExecutor);
        if (month.equals(compareTo)) {
            return first.thenApply(summary -> new MonthlyComparison(summary, summary));
        }

        CompletableFuture<MonthlySummary> second =
                CompletableFuture.supplyAsync(() -> service.getMonthlySummary(compareTo), transactionExecutor);
        return first.thenCombine(second, MonthlyComparison::new);
    }
}
