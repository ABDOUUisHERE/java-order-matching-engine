package com.trading.app.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trading.app.persistence.TradingRepository;
import com.trading.core.model.*;
import com.trading.core.validation.CommandValidator;
import com.trading.runtime.MatchingEngine;
import com.trading.runtime.ResultCallback;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.*;

@Service
public class TradingService {

    private static final Logger log = LoggerFactory.getLogger(TradingService.class);

    private final MatchingEngine engine;
    private final TradingRepository repository;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, CompletableFuture<Object>> pendingRequests = new ConcurrentHashMap<>();

    public TradingService(MatchingEngine engine, TradingRepository repository,
                          StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.engine = engine;
        this.repository = repository;
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    public OrderResult placeOrder(OrderCommand cmd) {
        String idempotencyKey = cmd.owner() + ":" + cmd.requestId();

        // Check idempotency
        Optional<String> existing = repository.findCommandResult(cmd.owner(), cmd.requestId());
        if (existing.isPresent()) {
            try {
                return objectMapper.readValue(existing.get(), OrderResult.class);
            } catch (Exception e) {
                throw new RuntimeException("Failed to deserialize cached result", e);
            }
        }

        // Validate
        Instrument instrument = engine.getInstrument(cmd.symbol());
        if (instrument == null) {
            throw new IllegalArgumentException("Unknown instrument: " + cmd.symbol());
        }
        Optional<CommandReject> reject = CommandValidator.validate(cmd, instrument);
        if (reject.isPresent()) {
            throw new ValidationException(reject.get());
        }

        // Submit and wait
        CompletableFuture<OrderResult> future = new CompletableFuture<>();
        boolean published = engine.submitOrder(cmd, new ResultCallback() {
            @Override
            public void onOrderResult(OrderResult result) {
                try {
                    repository.persistOrderResult(cmd, result, result.sequenceNumber());
                    updateBookCache(cmd.symbol());
                } catch (Exception e) {
                    log.error("Failed to persist order result", e);
                }
                future.complete(result);
            }

            @Override
            public void onCancelResult(CancelResult result) {}

            @Override
            public void onError(Exception e) {
                future.completeExceptionally(e);
            }
        });

        if (!published) {
            throw new BackpressureException("Engine is saturated, please retry");
        }

        try {
            return future.get(10, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new RuntimeException("Order processing timed out - outcome unknown. Query by requestId: " + cmd.requestId());
        } catch (ExecutionException e) {
            throw new RuntimeException("Order processing failed", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while waiting for order result");
        }
    }

    public CancelResult cancelOrder(long orderId, String owner, String requestId) {
        Optional<String> existing = repository.findCommandResult(owner, requestId);
        if (existing.isPresent()) {
            try {
                return objectMapper.readValue(existing.get(), CancelResult.class);
            } catch (Exception e) {
                throw new RuntimeException("Failed to deserialize cached result", e);
            }
        }

        CancelCommand cmd = new CancelCommand(owner, requestId, orderId);
        CompletableFuture<CancelResult> future = new CompletableFuture<>();

        boolean published = engine.submitCancel(cmd, new ResultCallback() {
            @Override
            public void onOrderResult(OrderResult result) {}

            @Override
            public void onCancelResult(CancelResult result) {
                try {
                    Optional<Map<String, Object>> orderRow = repository.findOrderById(orderId, owner);
                    String symbol = orderRow.map(r -> (String) r.get("symbol")).orElse("UNKNOWN");
                    repository.persistCancelResult(cmd, result, symbol, System.nanoTime());
                    updateBookCache(symbol);
                } catch (Exception e) {
                    log.error("Failed to persist cancel result", e);
                }
                future.complete(result);
            }

            @Override
            public void onError(Exception e) {
                future.completeExceptionally(e);
            }
        });

        if (!published) {
            throw new BackpressureException("Engine is saturated, please retry");
        }

        try {
            return future.get(10, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new RuntimeException("Cancel processing timed out - outcome unknown");
        } catch (ExecutionException e) {
            throw new RuntimeException("Cancel processing failed", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while waiting for cancel result");
        }
    }

    public Optional<Map<String, Object>> getOrder(long orderId, String owner) {
        return repository.findOrderById(orderId, owner);
    }

    public List<Map<String, Object>> listOrders(String owner, String symbol, String status, Long cursor, int limit) {
        return repository.findOrdersByOwner(owner, symbol, status, cursor, Math.min(limit, 100));
    }

    public Optional<String> getCommandResult(String owner, String requestId) {
        return repository.findCommandResult(owner, requestId);
    }

    public List<Map<String, Object>> getRecentTrades(String symbol, int limit) {
        return repository.findRecentTrades(symbol, limit);
    }

    public List<Map<String, Object>> getInstruments() {
        return engine.instruments().stream().map(inst -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("symbol", inst.symbol());
            m.put("tickSize", String.format("%.2f", inst.tickSize() / 100.0));
            m.put("lotSize", inst.lotSize());
            m.put("minPrice", String.format("%.2f", inst.minPrice() / 100.0));
            m.put("maxPrice", String.format("%.2f", inst.maxPrice() / 100.0));
            m.put("minQuantity", inst.minQuantity());
            m.put("maxQuantity", inst.maxQuantity());
            m.put("active", inst.active());
            return m;
        }).toList();
    }

    public Map<String, Object> getBookSnapshot(String symbol, int depth) {
        try {
            String cached = redis.opsForValue().get("book:" + symbol);
            if (cached != null) {
                return objectMapper.readValue(cached, Map.class);
            }
        } catch (Exception e) {
            log.warn("Redis unavailable, using live book: {}", e.getMessage());
        }
        return buildBookSnapshot(symbol, depth);
    }

    private void updateBookCache(String symbol) {
        try {
            Map<String, Object> snapshot = buildBookSnapshot(symbol, 20);
            String json = objectMapper.writeValueAsString(snapshot);
            redis.opsForValue().set("book:" + symbol, json);
        } catch (Exception e) {
            log.warn("Failed to update Redis cache: {}", e.getMessage());
        }
    }

    private Map<String, Object> buildBookSnapshot(String symbol, int depth) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("symbol", symbol);

        // Find the partition and book for this symbol
        for (int i = 0; i < 2; i++) {
            var partition = engine.getPartition(i);
            var book = partition.getBook(symbol);
            if (book != null) {
                List<List<Object>> bids = new ArrayList<>();
                int count = 0;
                for (var entry : book.bids().entrySet()) {
                    if (count++ >= depth) break;
                    bids.add(List.of(formatPrice(entry.getKey()), entry.getValue().totalQuantity()));
                }

                List<List<Object>> asks = new ArrayList<>();
                count = 0;
                for (var entry : book.asks().entrySet()) {
                    if (count++ >= depth) break;
                    asks.add(List.of(formatPrice(entry.getKey()), entry.getValue().totalQuantity()));
                }

                snapshot.put("bids", bids);
                snapshot.put("asks", asks);
                break;
            }
        }
        return snapshot;
    }

    private String formatPrice(long ticks) {
        return String.format("%.2f", ticks / 100.0);
    }

    public static class ValidationException extends RuntimeException {
        private final CommandReject reject;
        public ValidationException(CommandReject reject) {
            super(reject.message());
            this.reject = reject;
        }
        public CommandReject getReject() { return reject; }
    }

    public static class BackpressureException extends RuntimeException {
        public BackpressureException(String message) { super(message); }
    }
}
