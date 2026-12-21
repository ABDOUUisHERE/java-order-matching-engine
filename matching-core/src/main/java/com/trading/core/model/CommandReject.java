package com.trading.core.model;

public record CommandReject(
        String requestId,
        RejectReason reason,
        String message
) {
}
