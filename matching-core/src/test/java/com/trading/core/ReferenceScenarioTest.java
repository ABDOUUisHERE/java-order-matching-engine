package com.trading.core;

import com.trading.core.book.OrderBook;
import com.trading.core.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ReferenceScenarioTest {

    private static final Instrument ALPHA_USD = new Instrument(
            "ALPHA-USD", 1, 1, 1, 1_000_000, 1, 1_000_000, true);

    private OrderBook book;
    private long seq;

    @BeforeEach
    void setUp() {
        book = new OrderBook(ALPHA_USD, 1, 1);
        seq = 0;
    }

    private OrderResult place(String owner, String reqId, Side side, OrderType type, long price, long qty) {
        OrderCommand cmd = new OrderCommand(owner, reqId, "ALPHA-USD", side, type, price, qty);
        OrderResult result = book.placeOrder(cmd, ++seq, Instant.now());
        book.checkInvariants();
        return result;
    }

    @Test
    void referenceScenario() {
        // Step 1: Alice sells A, 5 lots at 100.00 (10000 ticks)
        OrderResult a = place("alice", "req-A", Side.SELL, OrderType.LIMIT, 10000, 5);
        assertThat(a.status()).isEqualTo(OrderStatus.OPEN);
        assertThat(a.trades()).isEmpty();
        assertThat(book.asks()).hasSize(1);

        // Step 2: Bob sells B, 4 lots at 100.00
        OrderResult b = place("bob", "req-B", Side.SELL, OrderType.LIMIT, 10000, 4);
        assertThat(b.status()).isEqualTo(OrderStatus.OPEN);
        assertThat(b.trades()).isEmpty();
        assertThat(book.asks()).hasSize(1); // same price level

        // Step 3: Alice sells C, 3 lots at 101.00 (10100 ticks)
        OrderResult c = place("alice", "req-C", Side.SELL, OrderType.LIMIT, 10100, 3);
        assertThat(c.status()).isEqualTo(OrderStatus.OPEN);
        assertThat(c.trades()).isEmpty();
        assertThat(book.asks()).hasSize(2); // two price levels

        // Step 4: Chloe buys D, 7 lots limited at 101.00
        // Should match: 5 with A at 100.00, then 2 with B at 100.00
        OrderResult d = place("chloe", "req-D", Side.BUY, OrderType.LIMIT, 10100, 7);
        assertThat(d.trades()).hasSize(2);

        Trade t1 = d.trades().get(0);
        assertThat(t1.makerOrderId()).isEqualTo(a.orderId()); // A is maker
        assertThat(t1.price()).isEqualTo(10000); // maker price
        assertThat(t1.quantity()).isEqualTo(5);

        Trade t2 = d.trades().get(1);
        assertThat(t2.makerOrderId()).isEqualTo(b.orderId()); // B is maker
        assertThat(t2.price()).isEqualTo(10000); // maker price
        assertThat(t2.quantity()).isEqualTo(2);

        assertThat(d.status()).isEqualTo(OrderStatus.FILLED);
        assertThat(d.filledQuantity()).isEqualTo(7);

        // A is fully filled
        assertThat(book.getOrder(a.orderId())).isNull(); // removed from book

        // B has 2 remaining
        Order bOrder = book.getOrder(b.orderId());
        assertThat(bOrder).isNotNull();
        assertThat(bOrder.openQuantity()).isEqualTo(2);
        assertThat(bOrder.status()).isEqualTo(OrderStatus.PARTIALLY_FILLED);

        // C untouched
        assertThat(book.getOrder(c.orderId()).openQuantity()).isEqualTo(3);

        // Step 5: Chloe buys E, 6 lots MARKET
        // Should match: 2 with B at 100.00, then 3 with C at 101.00, then expire 1
        OrderResult e = place("chloe", "req-E", Side.BUY, OrderType.MARKET, 0, 6);
        assertThat(e.trades()).hasSize(2);

        Trade t3 = e.trades().get(0);
        assertThat(t3.makerOrderId()).isEqualTo(b.orderId());
        assertThat(t3.price()).isEqualTo(10000);
        assertThat(t3.quantity()).isEqualTo(2);

        Trade t4 = e.trades().get(1);
        assertThat(t4.makerOrderId()).isEqualTo(c.orderId());
        assertThat(t4.price()).isEqualTo(10100);
        assertThat(t4.quantity()).isEqualTo(3);

        assertThat(e.filledQuantity()).isEqualTo(5);
        assertThat(e.expiredQuantity()).isEqualTo(1);
        assertThat(e.status()).isEqualTo(OrderStatus.EXPIRED);

        // Book should be empty
        assertThat(book.orderCount()).isZero();
        assertThat(book.bids()).isEmpty();
        assertThat(book.asks()).isEmpty();
    }

    @Test
    void noMatchWhenBuyLimitBelowBestAsk() {
        place("alice", "req-1", Side.SELL, OrderType.LIMIT, 10000, 5);
        OrderResult buy = place("bob", "req-2", Side.BUY, OrderType.LIMIT, 9999, 3);
        assertThat(buy.trades()).isEmpty();
        assertThat(buy.status()).isEqualTo(OrderStatus.OPEN);
        assertThat(book.orderCount()).isEqualTo(2);
    }

    @Test
    void marketOrderOnEmptyBookExpires() {
        OrderResult result = place("bob", "req-1", Side.BUY, OrderType.MARKET, 0, 10);
        assertThat(result.trades()).isEmpty();
        assertThat(result.status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(result.expiredQuantity()).isEqualTo(10);
    }

    @Test
    void selfTradePreventionExpiresTakerRemainder() {
        place("alice", "req-sell", Side.SELL, OrderType.LIMIT, 10000, 5);
        place("bob", "req-sell2", Side.SELL, OrderType.LIMIT, 10000, 3);

        // Alice tries to buy, hits her own sell first
        OrderResult buy = place("alice", "req-buy", Side.BUY, OrderType.LIMIT, 10000, 4);
        assertThat(buy.trades()).isEmpty();
        assertThat(buy.status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(buy.expiredQuantity()).isEqualTo(4);

        // Alice's sell remains
        assertThat(book.orderCount()).isEqualTo(2);
    }

    @Test
    void cancelOpenOrder() {
        OrderResult a = place("alice", "req-A", Side.SELL, OrderType.LIMIT, 10000, 5);
        CancelResult cancel = book.cancelOrder(a.orderId(), "alice");
        assertThat(cancel.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(cancel.cancelledQuantity()).isEqualTo(5);
        assertThat(book.orderCount()).isZero();
    }

    @Test
    void cancelAfterPartialFill() {
        place("alice", "req-A", Side.SELL, OrderType.LIMIT, 10000, 5);
        // Buy 2 of alice's 5
        place("bob", "req-B", Side.BUY, OrderType.LIMIT, 10000, 2);
        // Now alice's order has 3 open
        Order aliceOrder = book.getOrder(1L);
        assertThat(aliceOrder.openQuantity()).isEqualTo(3);

        CancelResult cancel = book.cancelOrder(1L, "alice");
        assertThat(cancel.status()).isEqualTo(OrderStatus.FILLED);
        assertThat(cancel.filledQuantity()).isEqualTo(2);
        assertThat(cancel.cancelledQuantity()).isEqualTo(3);
    }

    @Test
    void cancelFilledOrderFails() {
        place("alice", "req-A", Side.SELL, OrderType.LIMIT, 10000, 5);
        place("bob", "req-B", Side.BUY, OrderType.LIMIT, 10000, 5);
        // alice's order is now FILLED
        CancelResult cancel = book.cancelOrder(1L, "alice");
        assertThat(cancel.rejectReason()).isEqualTo(RejectReason.ORDER_NOT_OPEN);
    }

    @Test
    void cancelByWrongOwnerFails() {
        OrderResult a = place("alice", "req-A", Side.SELL, OrderType.LIMIT, 10000, 5);
        CancelResult cancel = book.cancelOrder(a.orderId(), "bob");
        assertThat(cancel.rejectReason()).isEqualTo(RejectReason.ORDER_NOT_OPEN);
    }
}
