package com.trading.core.model;

public record Trade(
        long tradeId,
        long makerOrderId,
        long takerOrderId,
        long price,
        long quantity
) {
    public Trade {
        if (quantity <= 0) throw new IllegalArgumentException("trade quantity must be positive");
        if (price <= 0) throw new IllegalArgumentException("trade price must be positive");
    }
}
