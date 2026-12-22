package com.ebanx.ipkiss.service;

import com.ebanx.ipkiss.model.AccountBalance;
import com.ebanx.ipkiss.model.DepositResponse;
import com.ebanx.ipkiss.model.EventRequest;
import com.ebanx.ipkiss.model.EventResponse;
import com.ebanx.ipkiss.model.TransferResponse;
import com.ebanx.ipkiss.model.WithdrawResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountServiceTest {

    private AccountService service;

    @BeforeEach
    void setUp() {
        service = new AccountService();
    }

    @Test
    void resetClearsAllAccounts() {
        service.processEvent(new EventRequest("deposit", null, "100", 50L));
        service.processEvent(new EventRequest("deposit", null, "200", 25L));

        service.reset();

        assertEquals(OptionalLong.empty(), service.getBalance("100"));
        assertEquals(OptionalLong.empty(), service.getBalance("200"));
    }

    @Test
    void depositCreatesNewAccountAndCreditsExistingAccount() {
        Optional<EventResponse> first = service.processEvent(new EventRequest("deposit", null, "100", 10L));
        assertTrue(first.isPresent());
        DepositResponse firstResp = assertInstanceOf(DepositResponse.class, first.get());
        assertEquals(new AccountBalance("100", 10L), firstResp.destination());

        Optional<EventResponse> second = service.processEvent(new EventRequest("deposit", null, "100", 15L));
        assertTrue(second.isPresent());
        DepositResponse secondResp = assertInstanceOf(DepositResponse.class, second.get());
        assertEquals(new AccountBalance("100", 25L), secondResp.destination());
        assertEquals(OptionalLong.of(25L), service.getBalance("100"));
    }

    @Test
    void withdrawReturnsEmptyForMissingAccount() {
        Optional<EventResponse> result = service.processEvent(new EventRequest("withdraw", "missing", null, 10L));
        assertTrue(result.isEmpty());
        assertEquals(OptionalLong.empty(), service.getBalance("missing"));
    }

    @Test
    void withdrawDebitsPartialAndExactFullBalanceWhileRetainingZeroAccount() {
        service.processEvent(new EventRequest("deposit", null, "100", 15L));

        Optional<EventResponse> partial = service.processEvent(new EventRequest("withdraw", "100", null, 5L));
        assertTrue(partial.isPresent());
        WithdrawResponse partialResp = assertInstanceOf(WithdrawResponse.class, partial.get());
        assertEquals(new AccountBalance("100", 10L), partialResp.origin());
        assertEquals(OptionalLong.of(10L), service.getBalance("100"));

        Optional<EventResponse> full = service.processEvent(new EventRequest("withdraw", "100", null, 10L));
        assertTrue(full.isPresent());
        WithdrawResponse fullResp = assertInstanceOf(WithdrawResponse.class, full.get());
        assertEquals(new AccountBalance("100", 0L), fullResp.origin());
        assertEquals(OptionalLong.of(0L), service.getBalance("100"));
    }

    @Test
    void withdrawThrowsInsufficientBalanceWithoutMutatingAccount() {
        service.processEvent(new EventRequest("deposit", null, "100", 15L));

        assertThrows(InsufficientBalanceException.class,
                () -> service.processEvent(new EventRequest("withdraw", "100", null, 16L)));
        assertEquals(OptionalLong.of(15L), service.getBalance("100"));

        service.processEvent(new EventRequest("withdraw", "100", null, 15L));
        assertEquals(OptionalLong.of(0L), service.getBalance("100"));

        assertThrows(InsufficientBalanceException.class,
                () -> service.processEvent(new EventRequest("withdraw", "100", null, 1L)));
        assertEquals(OptionalLong.of(0L), service.getBalance("100"));
    }

    @Test
    void transferReturnsEmptyForMissingOriginAndDoesNotCreateDestination() {
        Optional<EventResponse> result = service.processEvent(new EventRequest("transfer", "missing", "300", 15L));
        assertTrue(result.isEmpty());
        assertEquals(OptionalLong.empty(), service.getBalance("300"));
    }

    @Test
    void transferDebitsOriginCreditsDestinationAndPreservesZeroOrigin() {
        service.processEvent(new EventRequest("deposit", null, "100", 15L));

        Optional<EventResponse> result = service.processEvent(new EventRequest("transfer", "100", "300", 15L));
        assertTrue(result.isPresent());
        TransferResponse resp = assertInstanceOf(TransferResponse.class, result.get());
        assertEquals(new AccountBalance("100", 0L), resp.origin());
        assertEquals(new AccountBalance("300", 15L), resp.destination());
        assertEquals(OptionalLong.of(0L), service.getBalance("100"));
        assertEquals(OptionalLong.of(15L), service.getBalance("300"));
    }

    @Test
    void transferThrowsInsufficientBalanceWithoutMutatingOrCreatingAccounts() {
        service.processEvent(new EventRequest("deposit", null, "100", 15L));

        // Missing destination must NOT be created
        assertThrows(InsufficientBalanceException.class,
                () -> service.processEvent(new EventRequest("transfer", "100", "300", 25L)));
        assertEquals(OptionalLong.of(15L), service.getBalance("100"));
        assertEquals(OptionalLong.empty(), service.getBalance("300"));

        // Existing destination must NOT be credited
        service.processEvent(new EventRequest("deposit", null, "200", 40L));
        assertThrows(InsufficientBalanceException.class,
                () -> service.processEvent(new EventRequest("transfer", "100", "200", 16L)));
        assertEquals(OptionalLong.of(15L), service.getBalance("100"));
        assertEquals(OptionalLong.of(40L), service.getBalance("200"));

        // Self-transfer exceeding balance must still fail
        assertThrows(InsufficientBalanceException.class,
                () -> service.processEvent(new EventRequest("transfer", "100", "100", 16L)));
        assertEquals(OptionalLong.of(15L), service.getBalance("100"));
    }

    @Test
    void transferToSameOriginAndDestinationIsNoOpWithoutOverflow() {
        service.processEvent(new EventRequest("deposit", null, "100", Long.MAX_VALUE));

        Optional<EventResponse> result = service.processEvent(new EventRequest("transfer", "100", "100", 100L));
        assertTrue(result.isPresent());
        TransferResponse resp = assertInstanceOf(TransferResponse.class, result.get());
        assertEquals(new AccountBalance("100", Long.MAX_VALUE), resp.origin());
        assertEquals(new AccountBalance("100", Long.MAX_VALUE), resp.destination());
        assertEquals(OptionalLong.of(Long.MAX_VALUE), service.getBalance("100"));
    }

    @Test
    void unknownEventTypeAndBlankGetBalanceReturnEmptyWithoutSideEffects() {
        assertTrue(service.processEvent(new EventRequest("unknown", "100", "200", 10L)).isEmpty());
        assertEquals(OptionalLong.empty(), service.getBalance("100"));
        assertEquals(OptionalLong.empty(), service.getBalance("200"));

        assertEquals(OptionalLong.empty(), service.getBalance("nonexistent"));
        assertEquals(OptionalLong.empty(), service.getBalance("nonexistent"));
        assertTrue(service.processEvent(new EventRequest("withdraw", "nonexistent", null, 1L)).isEmpty());

        assertEquals(OptionalLong.empty(), service.getBalance(null));
        assertEquals(OptionalLong.empty(), service.getBalance("   "));
    }

    static Stream<EventRequest> invalidRequests() {
        return Stream.of(
                null,
                new EventRequest(null, null, "100", 10L),
                new EventRequest("  ", null, "100", 10L),
                new EventRequest("deposit", null, "100", null),
                new EventRequest("deposit", null, "100", 0L),
                new EventRequest("deposit", null, "100", -1L),
                new EventRequest("withdraw", "100", null, 0L),
                new EventRequest("transfer", "100", "200", 0L),
                new EventRequest("deposit", null, null, 10L),
                new EventRequest("deposit", null, "   ", 10L),
                new EventRequest("withdraw", null, null, 10L),
                new EventRequest("withdraw", " ", null, 10L),
                new EventRequest("transfer", null, "300", 10L),
                new EventRequest("transfer", " ", "300", 10L),
                new EventRequest("transfer", "100", null, 10L),
                new EventRequest("transfer", "100", " ", 10L)
        );
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void rejectsInvalidRequestsWithIllegalArgumentException(EventRequest request) {
        assertThrows(IllegalArgumentException.class, () -> service.processEvent(request));
    }

    @Test
    void rejectsLongOverflowInDepositAndTransferWithoutCorruptingBalances() {
        service.processEvent(new EventRequest("deposit", null, "dest", Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class,
                () -> service.processEvent(new EventRequest("deposit", null, "dest", 1L)));
        assertEquals(OptionalLong.of(Long.MAX_VALUE), service.getBalance("dest"));

        service.processEvent(new EventRequest("deposit", null, "origin", 10L));
        assertThrows(IllegalArgumentException.class,
                () -> service.processEvent(new EventRequest("transfer", "origin", "dest", 1L)));
        assertEquals(OptionalLong.of(10L), service.getBalance("origin"));
        assertEquals(OptionalLong.of(Long.MAX_VALUE), service.getBalance("dest"));
    }

    @Test
    void concurrentDepositsAndTransfersConserveTotalBalance() throws Exception {
        int accountCount = 4;
        int workers = 8;
        int opsPerWorker = 250;
        for (int i = 0; i < accountCount; i++) {
            service.processEvent(new EventRequest("deposit", null, String.valueOf(i), 50L));
        }

        AtomicLong netInjected = new AtomicLong(accountCount * 50L);
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(workers);

        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int w = 0; w < workers; w++) {
                final int workerId = w;
                tasks.add(() -> {
                    startGate.await();
                    for (int step = 0; step < opsPerWorker; step++) {
                        String from = String.valueOf((workerId + step) % accountCount);
                        String to = String.valueOf((workerId + step + 1) % accountCount);
                        if (step % 4 == 0) {
                            service.processEvent(new EventRequest("deposit", null, to, 10L));
                            netInjected.addAndGet(10L);
                        } else if (step % 4 == 1) {
                            try {
                                service.processEvent(new EventRequest("withdraw", from, null, 12L));
                                netInjected.addAndGet(-12L);
                            } catch (InsufficientBalanceException ignored) {
                                // Failed withdrawal must not alter balances or netInjected
                            }
                        } else {
                            try {
                                service.processEvent(new EventRequest("transfer", from, to, 15L));
                            } catch (InsufficientBalanceException ignored) {
                                // Failed transfer must preserve both balances
                            }
                        }
                    }
                    return null;
                });
            }

            List<Future<Void>> futures = new ArrayList<>();
            for (Callable<Void> task : tasks) {
                futures.add(pool.submit(task));
            }
            startGate.countDown();
            for (Future<Void> future : futures) {
                future.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }

        long sum = 0L;
        for (int i = 0; i < accountCount; i++) {
            long balance = service.getBalance(String.valueOf(i)).orElseThrow();
            assertTrue(balance >= 0L);
            sum += balance;
        }
        assertEquals(netInjected.get(), sum);
    }
}
