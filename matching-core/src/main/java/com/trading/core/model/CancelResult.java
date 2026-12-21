package com.trading.core.model;

public record CancelResult(
        long orderId,
        String requestId,
        OrderStatus status,
        long filledQuantity,
        long cancelledQuantity,
        TerminationReason terminationReason,
        RejectReason rejectReason
) {
    public static CancelResult success(Order order) {
        return new CancelResult(
                order.orderId(), null, order.status(),
                order.filledQuantity(), order.cancelledQuantity(),
                order.terminationReason(), null
        );
    }

    public static CancelResult rejected(long orderId, RejectReason reason) {
        return new CancelResult(orderId, null, null, 0, 0, null, reason);
    }
}
