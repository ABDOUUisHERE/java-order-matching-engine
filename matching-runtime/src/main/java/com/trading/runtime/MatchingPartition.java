package com.trading.runtime;

import com.trading.core.book.OrderBook;
import com.trading.core.model.*;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class MatchingPartition {

    private final int partitionId;
    private final Map<String, OrderBook> books = new ConcurrentHashMap<>();
    private final Map<String, Instrument> instruments;
    private long symbolSequence;

    public MatchingPartition(int partitionId, Map<String, Instrument> instruments, long startOrderId, long startTradeId) {
        this.partitionId = partitionId;
        this.instruments = instruments;
        this.symbolSequence = 0;
        for (var entry : instruments.entrySet()) {
            books.put(entry.getKey(), new OrderBook(entry.getValue(), startOrderId, startTradeId));
        }
    }

    public void restoreSymbolSequence(long sequence) {
        if (sequence > symbolSequence) {
            symbolSequence = sequence;
        }
    }

    public OrderResult processOrder(OrderCommand cmd) {
        OrderBook book = books.get(cmd.symbol());
        if (book == null) {
            throw new IllegalArgumentException("Unknown symbol: " + cmd.symbol());
        }
        return book.placeOrder(cmd, ++symbolSequence, Instant.now());
    }

    public CancelResult processCancel(CancelCommand cmd) {
        for (OrderBook book : books.values()) {
            Order order = book.getOrder(cmd.orderId());
            if (order != null) {
                return book.cancelOrder(cmd.orderId(), cmd.owner());
            }
        }
        return CancelResult.rejected(cmd.orderId(), RejectReason.ORDER_NOT_OPEN);
    }

    public int partitionId() { return partitionId; }
    public OrderBook getBook(String symbol) { return books.get(symbol); }
}
