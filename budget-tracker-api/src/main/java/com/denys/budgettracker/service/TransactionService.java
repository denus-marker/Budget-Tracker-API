package com.denys.budgettracker.service;

import com.denys.budgettracker.dto.MonthlySummary;
import com.denys.budgettracker.dto.TransactionRequest;
import com.denys.budgettracker.dto.TransactionResponse;
import com.denys.budgettracker.exception.TransactionNotFoundException;
import com.denys.budgettracker.model.Transaction;
import com.denys.budgettracker.repository.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class TransactionService {
    private final TransactionRepository transactionRepository;

    public TransactionService(TransactionRepository transactionRepository) {
        this.transactionRepository = transactionRepository;
    }

    public List<TransactionResponse> getAllTransactions(){
        return transactionRepository.findAll()
                .stream().map(this::toResponse)
                .toList();
    }

    public TransactionResponse getTransactionById(Long id){
        Transaction transaction =   transactionRepository.findById(id)
                .orElseThrow( () -> new TransactionNotFoundException(id));

        return toResponse(transaction);
    }

    @Transactional
    public void deleteTransaction(Long id) {
        transactionRepository.delete(findForWrite(id));
    }

    @Transactional
    public TransactionResponse updateTransaction(Long id, TransactionRequest request) {
        Transaction transaction = findForWrite(id);

        transaction.setDescription(request.description());
        transaction.setAmount(request.amount());
        transaction.setType(request.type());
        transaction.setCategory(request.category());
        transaction.setDate(request.date());

        return toResponse(transaction);
    }

    @Transactional
    public TransactionResponse createTransaction(TransactionRequest request){
        Transaction transaction = new Transaction();

        transaction.setDescription(request.description());
        transaction.setAmount(request.amount());
        transaction.setType(request.type());
        transaction.setCategory(request.category());
        transaction.setDate(request.date());

        Transaction savedTransaction = transactionRepository.save(transaction);

        return toResponse(savedTransaction);
    }

    public MonthlySummary getMonthlySummary(YearMonth month) {
        BigDecimal income = BigDecimal.ZERO.setScale(2);
        BigDecimal expenses = BigDecimal.ZERO.setScale(2);

        for (TransactionRepository.MonthlyTotal total :
                transactionRepository.sumByType(month.atDay(1), month.atEndOfMonth())) {
            switch (total.getType()) {
                case INCOME -> income = total.getAmount();
                case EXPENSE -> expenses = total.getAmount();
            }
        }

        return new MonthlySummary(month, income, expenses, income.subtract(expenses));
    }

    private Transaction findForWrite(Long id) {
        return transactionRepository.findByIdForWrite(id)
                .orElseThrow(() -> new TransactionNotFoundException(id));
    }

    private TransactionResponse toResponse(Transaction transaction) {
        return new TransactionResponse(
                transaction.getId(),
                transaction.getDescription(),
                transaction.getAmount(),
                transaction.getType(),
                transaction.getCategory(),
                transaction.getDate()
        );
    }
}
