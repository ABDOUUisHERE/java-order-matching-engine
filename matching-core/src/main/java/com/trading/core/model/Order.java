package com.trading.core.model;

import java.time.Instant;

public final class Order {

    private final long orderId;
    private final String owner;
    private final String symbol;
    private final Side side;
    private final OrderType type;
    private final long price;
    private final long initialQuantity;
    private long filledQuantity;
    private long cancelledQuantity;
    private long expiredQuantity;
    private OrderStatus status;
    private TerminationReason terminationReason;
    private final long sequenceNumber;
    private final Instant createdAt;

    public Order(long orderId, String owner, String symbol, Side side, OrderType type,
                 long price, long initialQuantity, long sequenceNumber, Instant createdAt) {
        this.orderId = orderId;
        this.owner = owner;
        this.symbol = symbol;
        this.side = side;
        this.type = type;
        this.price = price;
        this.initialQuantity = initialQuantity;
        this.filledQuantity = 0;
        this.cancelledQuantity = 0;
        this.expiredQuantity = 0;
        this.status = OrderStatus.OPEN;
        this.sequenceNumber = sequenceNumber;
        this.createdAt = createdAt;
    }

    public long openQuantity() {
        return initialQuantity - filledQuantity - cancelledQuantity - expiredQuantity;
    }

    public void fill(long qty) {
        if (qty <= 0 || qty > openQuantity()) {
            throw new IllegalStateException("Invalid fill quantity: " + qty + ", open: " + openQuantity());
        }
        filledQuantity += qty;
        status = openQuantity() == 0 ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
        if (status == OrderStatus.FILLED) {
            terminationReason = TerminationReason.FULLY_FILLED;
        }
    }

    public void cancel() {
        if (!isOpen()) throw new IllegalStateException("Cannot cancel order in status " + status);
        cancelledQuantity = openQuantity();
        status = filledQuantity > 0 ? OrderStatus.FILLED : OrderStatus.CANCELLED;
        terminationReason = filledQuantity > 0 ? TerminationReason.FULLY_FILLED : TerminationReason.CANCELLED_BY_OWNER;
    }

    public void expire(TerminationReason reason) {
        if (!isOpen()) throw new IllegalStateException("Cannot expire order in status " + status);
        expiredQuantity = openQuantity();
        status = OrderStatus.EXPIRED;
        terminationReason = reason;
    }

    public boolean isOpen() {
        return status == OrderStatus.OPEN || status == OrderStatus.PARTIALLY_FILLED;
    }

    public long orderId() { return orderId; }
    public String owner() { return owner; }
    public String symbol() { return symbol; }
    public Side side() { return side; }
    public OrderType type() { return type; }
    public long price() { return price; }
    public long initialQuantity() { return initialQuantity; }
    public long filledQuantity() { return filledQuantity; }
    public long cancelledQuantity() { return cancelledQuantity; }
    public long expiredQuantity() { return expiredQuantity; }
    public OrderStatus status() { return status; }
    public TerminationReason terminationReason() { return terminationReason; }
    public long sequenceNumber() { return sequenceNumber; }
    public Instant createdAt() { return createdAt; }
}
