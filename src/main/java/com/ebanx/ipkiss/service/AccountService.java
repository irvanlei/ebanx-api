package com.ebanx.ipkiss.service;

import com.ebanx.ipkiss.model.AccountBalance;
import com.ebanx.ipkiss.model.DepositResponse;
import com.ebanx.ipkiss.model.EventRequest;
import com.ebanx.ipkiss.model.EventResponse;
import com.ebanx.ipkiss.model.TransferResponse;
import com.ebanx.ipkiss.model.WithdrawResponse;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;

@Service
public class AccountService {

    private final Map<String, Long> accounts = new HashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    public void reset() {
        lock.writeLock().lock();
        try {
            accounts.clear();
        } finally {
            lock.writeLock().unlock();
        }
    }

    public OptionalLong getBalance(String accountId) {
        if (accountId == null || accountId.isBlank()) {
            return OptionalLong.empty();
        }
        lock.readLock().lock();
        try {
            Long balance = accounts.get(accountId);
            return balance != null ? OptionalLong.of(balance) : OptionalLong.empty();
        } finally {
            lock.readLock().unlock();
        }
    }

    public Optional<EventResponse> processEvent(EventRequest request) {
        if (request == null || request.type() == null || request.type().isBlank()) {
            throw new IllegalArgumentException("Event type is required");
        }
        if (request.amount() == null || request.amount() <= 0) {
            throw new IllegalArgumentException("Event amount must be a positive integer");
        }

        long amount = request.amount();
        return switch (request.type()) {
            case "deposit" -> Optional.of(deposit(requireNonBlank(request.destination(), "destination"), amount));
            case "withdraw" -> withdraw(requireNonBlank(request.origin(), "origin"), amount);
            case "transfer" -> transfer(
                    requireNonBlank(request.origin(), "origin"),
                    requireNonBlank(request.destination(), "destination"),
                    amount
            );
            default -> Optional.empty();
        };
    }

    private EventResponse deposit(String destination, long amount) {
        lock.writeLock().lock();
        try {
            long current = accounts.getOrDefault(destination, 0L);
            long updated = addExactOrThrow(current, amount);
            accounts.put(destination, updated);
            return new DepositResponse(new AccountBalance(destination, updated));
        } finally {
            lock.writeLock().unlock();
        }
    }

    private Optional<EventResponse> withdraw(String origin, long amount) {
        lock.writeLock().lock();
        try {
            Long current = accounts.get(origin);
            if (current == null) {
                return Optional.empty();
            }
            if (current < amount) {
                throw new InsufficientBalanceException("Insufficient balance");
            }
            long updated = current - amount;
            accounts.put(origin, updated);
            return Optional.of(new WithdrawResponse(new AccountBalance(origin, updated)));
        } finally {
            lock.writeLock().unlock();
        }
    }

    private Optional<EventResponse> transfer(String origin, String destination, long amount) {
        lock.writeLock().lock();
        try {
            Long originBalance = accounts.get(origin);
            if (originBalance == null) {
                return Optional.empty();
            }
            if (originBalance < amount) {
                throw new InsufficientBalanceException("Insufficient balance");
            }
            if (origin.equals(destination)) {
                return Optional.of(new TransferResponse(
                        new AccountBalance(origin, originBalance),
                        new AccountBalance(destination, originBalance)
                ));
            }
            long destBalance = accounts.getOrDefault(destination, 0L);
            long newDestBalance = addExactOrThrow(destBalance, amount);
            long newOriginBalance = originBalance - amount;
            accounts.put(origin, newOriginBalance);
            accounts.put(destination, newDestBalance);
            return Optional.of(new TransferResponse(
                    new AccountBalance(origin, newOriginBalance),
                    new AccountBalance(destination, newDestBalance)
            ));
        } finally {
            lock.writeLock().unlock();
        }
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Field '" + fieldName + "' is required");
        }
        return value;
    }

    private static long addExactOrThrow(long a, long b) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("Account balance overflow", ex);
        }
    }
}
