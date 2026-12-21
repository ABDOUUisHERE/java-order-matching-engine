package com.trading.core.model;

public record CancelCommand(
        String owner,
        String requestId,
        long orderId
) {
    public CancelCommand {
        if (owner == null || owner.isBlank()) throw new IllegalArgumentException("owner required");
        if (requestId == null || requestId.isBlank()) throw new IllegalArgumentException("requestId required");
        if (orderId <= 0) throw new IllegalArgumentException("orderId must be positive");
    }
}
