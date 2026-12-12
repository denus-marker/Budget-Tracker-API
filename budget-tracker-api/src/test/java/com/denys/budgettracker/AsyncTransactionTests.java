package com.denys.budgettracker;

import com.denys.budgettracker.config.TransactionExecutorConfig;
import com.denys.budgettracker.controller.TransactionController;
import com.denys.budgettracker.dto.MonthlySummary;
import com.denys.budgettracker.exception.GlobalExceptionHandler;
import com.denys.budgettracker.service.TransactionService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class AsyncTransactionTests {
    private static final String TRANSACTIONS = "/api/transactions";

    @Autowired
    private MockMvc mvc;

    @Test
    void transactionRequestsCompleteAsynchronouslyAndKeepTheirHttpContract() throws Exception {
        long id = createTransaction("INCOME", "123.45", "2029-03-01");

        var list = mvc.perform(get(TRANSACTIONS))
                .andExpect(request().asyncStarted())
                .andReturn();
        mvc.perform(asyncDispatch(list))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == %s)]", id).isNotEmpty());

        var update = mvc.perform(put(TRANSACTIONS + "/{id}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transactionBody("EXPENSE", "30.25", "2029-03-02")))
                .andExpect(request().asyncStarted())
                .andReturn();
        mvc.perform(asyncDispatch(update))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((int) id))
                .andExpect(jsonPath("$.amount").value(30.25))
                .andExpect(jsonPath("$.type").value("EXPENSE"));

        var lookup = mvc.perform(get(TRANSACTIONS + "/{id}", id))
                .andExpect(request().asyncStarted())
                .andReturn();
        mvc.perform(asyncDispatch(lookup))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(30.25));

        mvc.perform(post(TRANSACTIONS).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.amount").exists());
    }

    @Test
    void onlyOneOfTwoConcurrentDeletesSucceeds() throws Exception {
        long id = createTransaction("EXPENSE", "15.00", "2029-04-04");
        MvcResult first = startDelete(id);
        MvcResult second = startDelete(id);

        var firstResponse = mvc.perform(asyncDispatch(first)).andReturn().getResponse();
        var secondResponse = mvc.perform(asyncDispatch(second)).andReturn().getResponse();
        assertThat(new int[]{firstResponse.getStatus(), secondResponse.getStatus()})
                .containsExactlyInAnyOrder(200, 404);
        var deleted = firstResponse.getStatus() == 200 ? firstResponse : secondResponse;
        var missing = firstResponse.getStatus() == 404 ? firstResponse : secondResponse;
        assertThat(deleted.getContentAsString()).isEmpty();
        assertThat(missing.getContentAsString()).contains("Transaction with id: " + id + " not found.");
    }

    @Test
    void comparesMonthlyTotalsAndValidatesMonthParameters() throws Exception {
        createTransaction("INCOME", "100.50", "2028-02-01");
        createTransaction("EXPENSE", "20.25", "2028-02-29");
        createTransaction("EXPENSE", "70.00", "2028-03-01");

        var comparison = mvc.perform(get(TRANSACTIONS + "/monthly-comparison")
                        .param("month", "2028-02")
                        .param("compareTo", "2028-01"))
                .andExpect(request().asyncStarted())
                .andReturn();
        mvc.perform(asyncDispatch(comparison))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month.month").value("2028-02"))
                .andExpect(jsonPath("$.month.income").value(100.50))
                .andExpect(jsonPath("$.month.expenses").value(20.25))
                .andExpect(jsonPath("$.month.balance").value(80.25))
                .andExpect(jsonPath("$.compareTo.balance").value(0.0));

        mvc.perform(get(TRANSACTIONS + "/monthly-comparison")
                        .param("month", "2028-13")
                        .param("compareTo", "2028-01"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void comparisonCanRunBothQueriesAtTheSameTime() throws Exception {
        CountDownLatch started = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        TransactionService service = new TransactionService(null) {
            @Override
            public MonthlySummary getMonthlySummary(YearMonth month) {
                started.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("The test did not release the report workers");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
                return new MonthlySummary(month, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
            }
        };

        try (var executor = Executors.newFixedThreadPool(2)) {
            var controller = new TransactionController(service, executor);
            var first = YearMonth.of(2028, 2);
            var second = first.minusMonths(1);
            var comparison = controller.compareMonths(first, second);
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(comparison).isNotDone();
            } finally {
                release.countDown();
            }
            var result = comparison.get(5, TimeUnit.SECONDS);
            assertThat(result.month().month()).isEqualTo(first);
            assertThat(result.compareTo().month()).isEqualTo(second);
        }
    }

    @Test
    void rejectsRequestsWhenTheDbWorkerQueueIsFull() throws Exception {
        var executor = new TransactionExecutorConfig().transactionExecutor();
        executor.initialize();
        CountDownLatch release = new CountDownLatch(1);
        try {
            for (int job = 0; job < executor.getMaxPoolSize() + executor.getQueueCapacity(); job++) {
                executor.execute(() -> {
                    try {
                        release.await();
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                });
            }

            var overloadedMvc = MockMvcBuilders.standaloneSetup(new TransactionController(null, executor))
                    .setControllerAdvice(new GlobalExceptionHandler())
                    .build();
            overloadedMvc.perform(get(TRANSACTIONS + "/{id}", 1))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.error").value("Too many transaction requests. Try again later."));
        } finally {
            release.countDown();
            executor.shutdown();
        }
    }

    private MvcResult startDelete(long id) throws Exception {
        return mvc.perform(delete(TRANSACTIONS + "/{id}", id))
                .andExpect(request().asyncStarted())
                .andReturn();
    }

    private long createTransaction(String type, String amount, String date) throws Exception {
        var creation = mvc.perform(post(TRANSACTIONS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transactionBody(type, amount, date)))
                .andExpect(request().asyncStarted())
                .andReturn();
        var result = mvc.perform(asyncDispatch(creation))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNumber())
                .andReturn();
        Number id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        return id.longValue();
    }

    private String transactionBody(String type, String amount, String date) {
        return """
                {"description":"Test transaction","amount":%s,"type":"%s","date":"%s"}
                """.formatted(amount, type, date);
    }
}
