package com.trading.core.model;

import java.util.List;

public record OrderResult(
        long orderId,
        String requestId,
        long sequenceNumber,
        OrderStatus status,
        long filledQuantity,
        long openQuantity,
        long expiredQuantity,
        long cancelledQuantity,
        TerminationReason terminationReason,
        List<Trade> trades
) {
    public static OrderResult from(Order order, List<Trade> trades) {
        return new OrderResult(
                order.orderId(),
                null,
                order.sequenceNumber(),
                order.status(),
                order.filledQuantity(),
                order.openQuantity(),
                order.expiredQuantity(),
                order.cancelledQuantity(),
                order.terminationReason(),
                List.copyOf(trades)
        );
    }
}
