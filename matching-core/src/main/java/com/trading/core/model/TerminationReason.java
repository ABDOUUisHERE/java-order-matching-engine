package com.trading.core.model;

public enum TerminationReason {
    FULLY_FILLED,
    CANCELLED_BY_OWNER,
    MARKET_NO_LIQUIDITY,
    SELF_TRADE_PREVENTED
}
