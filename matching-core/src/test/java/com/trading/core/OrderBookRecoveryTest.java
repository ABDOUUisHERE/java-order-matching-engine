package com.trading.core;

import com.trading.core.book.OrderBook;
import com.trading.core.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class OrderBookRecoveryTest {

    private static final Instrument ALPHA_USD = new Instrument(
            "ALPHA-USD", 1, 1, 1, 1_000_000, 1, 1_000_000, true);

    private OrderBook book;

    @BeforeEach
    void setUp() {
        book = new OrderBook(ALPHA_USD, 100, 50);
    }

    private Order storedOrder(long orderId, Side side, long price, long initialQty,
                              long filledQty, long seqNum) {
        Order order = new Order(orderId, "alice", "ALPHA-USD", side, OrderType.LIMIT,
                price, initialQty, seqNum, Instant.now());
        if (filledQty > 0) {
            order.fill(filledQty);
        }
        return order;
    }

    @Test
    void restoresAnOpenOrderOntoItsPriceLevel() {
        book.restoreOrder(storedOrder(7, Side.SELL, 10250, 4, 0, 12));

        assertThat(book.orderCount()).isEqualTo(1);
        assertThat(book.bestAsk()).contains(10250L);
        assertThat(book.asks().get(10250L).totalQuantity()).isEqualTo(4);
        assertThat(book.getOrder(7)).isNotNull();
        book.checkInvariants();
    }

    @Test
    void restoresOnlyTheRemainderOfAPartiallyFilledOrder() {
        Order partiallyFilled = storedOrder(7, Side.SELL, 10250, 10, 6, 12);
        assertThat(partiallyFilled.status()).isEqualTo(OrderStatus.PARTIALLY_FILLED);

        book.restoreOrder(partiallyFilled);

        assertThat(book.asks().get(10250L).totalQuantity()).isEqualTo(4);
        book.checkInvariants();
    }

    @Test
    void ignoresOrdersInATerminalState() {
        Order filled = storedOrder(7, Side.SELL, 10250, 4, 4, 12);
        Order cancelled = storedOrder(8, Side.SELL, 10300, 4, 0, 13);
        cancelled.cancel();
        Order expired = storedOrder(9, Side.SELL, 10350, 4, 0, 14);
        expired.expire(TerminationReason.SELF_TRADE_PREVENTED);

        book.restoreOrder(filled);
        book.restoreOrder(cancelled);
        book.restoreOrder(expired);

        assertThat(book.orderCount()).isZero();
        assertThat(book.asks()).isEmpty();
    }

    @Test
    void restoredOrdersKeepFifoPriorityWithinAPriceLevel() {
        book.restoreOrder(storedOrder(7, Side.SELL, 10250, 3, 0, 12));
        book.restoreOrder(storedOrder(8, Side.SELL, 10250, 3, 0, 13));

        OrderCommand taker = new OrderCommand("bob", "req-taker", "ALPHA-USD",
                Side.BUY, OrderType.LIMIT, 10250, 4);
        OrderResult result = book.placeOrder(taker, 1, Instant.now());

        // The older restored order fills first and in full.
        assertThat(result.trades()).hasSize(2);
        assertThat(result.trades().get(0).makerOrderId()).isEqualTo(7);
        assertThat(result.trades().get(0).quantity()).isEqualTo(3);
        assertThat(result.trades().get(1).makerOrderId()).isEqualTo(8);
        assertThat(result.trades().get(1).quantity()).isEqualTo(1);
        book.checkInvariants();
    }

    @Test
    void restoredOrderStaysCancellableById() {
        book.restoreOrder(storedOrder(7, Side.SELL, 10250, 4, 0, 12));

        CancelResult result = book.cancelOrder(7, "alice");

        assertThat(result.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(result.cancelledQuantity()).isEqualTo(4);
        assertThat(book.orderCount()).isZero();
        assertThat(book.asks()).isEmpty();
    }

    @Test
    void newOrdersContinueFromTheRecoveredIdentifiers() {
        book.restoreOrder(storedOrder(7, Side.SELL, 10250, 4, 0, 12));

        OrderCommand taker = new OrderCommand("bob", "req-taker", "ALPHA-USD",
                Side.BUY, OrderType.LIMIT, 10250, 4);
        OrderResult result = book.placeOrder(taker, 13, Instant.now());

        assertThat(result.orderId()).isEqualTo(100);
        assertThat(result.trades().get(0).tradeId()).isEqualTo(50);
    }
}
