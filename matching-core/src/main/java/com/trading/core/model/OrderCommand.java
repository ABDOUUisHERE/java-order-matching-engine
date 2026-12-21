package com.trading.core.model;

public record OrderCommand(
        String owner,
        String requestId,
        String symbol,
        Side side,
        OrderType type,
        long price,
        long quantity
) {
    public OrderCommand {
        if (owner == null || owner.isBlank()) throw new IllegalArgumentException("owner required");
        if (requestId == null || requestId.isBlank()) throw new IllegalArgumentException("requestId required");
        if (symbol == null || symbol.isBlank()) throw new IllegalArgumentException("symbol required");
        if (side == null) throw new IllegalArgumentException("side required");
        if (type == null) throw new IllegalArgumentException("type required");
        if (quantity <= 0) throw new IllegalArgumentException("quantity must be positive");
        if (type == OrderType.LIMIT && price <= 0) throw new IllegalArgumentException("LIMIT order requires positive price");
        if (type == OrderType.MARKET && price != 0) throw new IllegalArgumentException("MARKET order must not specify price");
    }
}
