package com.trading.core;

import com.trading.core.book.OrderBook;
import com.trading.core.model.*;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class GenerativeOrderBookTest {

    private static final Instrument INSTRUMENT = new Instrument(
            "TEST-USD", 1, 1, 1, 100_000, 1, 10_000, true);

    private static final String[] OWNERS = {"alice", "bob", "charlie"};
    private static final long[] PRICES = {9900, 9950, 10000, 10050, 10100};

    @RepeatedTest(20)
    void randomSequenceMatchesReferenceModel() {
        long seed = System.nanoTime();
        Random rng = new Random(seed);

        OrderBook book = new OrderBook(INSTRUMENT, 1, 1);
        ReferenceModel ref = new ReferenceModel();

        List<Long> openOrderIds = new ArrayList<>();
        int commandCount = 200 + rng.nextInt(300);

        try {
            for (int i = 0; i < commandCount; i++) {
                int action = rng.nextInt(10);
                if (action < 3 && !openOrderIds.isEmpty()) {
                    // Cancel
                    long orderId = openOrderIds.get(rng.nextInt(openOrderIds.size()));
                    String owner = OWNERS[rng.nextInt(OWNERS.length)];

                    CancelResult actual = book.cancelOrder(orderId, owner);
                    CancelResult expected = ref.cancelOrder(orderId, owner);

                    assertThat(actual.rejectReason()).as("cancel reject at cmd %d", i).isEqualTo(expected.rejectReason());
                    if (actual.rejectReason() == null) {
                        assertThat(actual.status()).isEqualTo(expected.status());
                        assertThat(actual.cancelledQuantity()).isEqualTo(expected.cancelledQuantity());
                        openOrderIds.remove(orderId);
                    }
                } else {
                    // Place order
                    String owner = OWNERS[rng.nextInt(OWNERS.length)];
                    Side side = rng.nextBoolean() ? Side.BUY : Side.SELL;
                    OrderType type = rng.nextInt(5) == 0 ? OrderType.MARKET : OrderType.LIMIT;
                    long price = type == OrderType.MARKET ? 0 : PRICES[rng.nextInt(PRICES.length)];
                    long qty = 1 + rng.nextInt(20);
                    String reqId = "req-" + i;

                    OrderCommand cmd = new OrderCommand(owner, reqId, "TEST-USD", side, type, price, qty);
                    long seq = i + 1;
                    Instant now = Instant.now();

                    OrderResult actual = book.placeOrder(cmd, seq, now);
                    OrderResult expected = ref.placeOrder(cmd, seq, now);

                    assertThat(actual.status()).as("status at cmd %d", i).isEqualTo(expected.status());
                    assertThat(actual.filledQuantity()).as("filled at cmd %d", i).isEqualTo(expected.filledQuantity());
                    assertThat(actual.openQuantity()).as("open at cmd %d", i).isEqualTo(expected.openQuantity());
                    assertThat(actual.expiredQuantity()).as("expired at cmd %d", i).isEqualTo(expected.expiredQuantity());
                    assertThat(actual.trades()).as("trade count at cmd %d", i).hasSameSizeAs(expected.trades());

                    for (int t = 0; t < actual.trades().size(); t++) {
                        assertThat(actual.trades().get(t).price()).isEqualTo(expected.trades().get(t).price());
                        assertThat(actual.trades().get(t).quantity()).isEqualTo(expected.trades().get(t).quantity());
                    }

                    if (actual.openQuantity() > 0) {
                        openOrderIds.add(actual.orderId());
                    }
                }

                book.checkInvariants();
            }
        } catch (AssertionError e) {
            throw new AssertionError("Failed with seed=" + seed + ": " + e.getMessage(), e);
        }
    }

    /**
     * Simple sequential reference model that mirrors OrderBook logic
     * but uses the simplest possible implementation for correctness verification.
     */
    static class ReferenceModel {
        private final TreeMap<Long, List<RefOrder>> bidLevels = new TreeMap<>(Comparator.reverseOrder());
        private final TreeMap<Long, List<RefOrder>> askLevels = new TreeMap<>();
        private final Map<Long, RefOrder> orderIndex = new HashMap<>();
        private long nextOrderId = 1;
        private long nextTradeId = 1;

        OrderResult placeOrder(OrderCommand cmd, long seq, Instant now) {
            long orderId = nextOrderId++;
            RefOrder taker = new RefOrder(orderId, cmd.owner(), cmd.side(), cmd.type(),
                    cmd.price(), cmd.quantity(), seq);

            List<Trade> trades = new ArrayList<>();
            TreeMap<Long, List<RefOrder>> opposite = taker.side == Side.BUY ? askLevels : bidLevels;

            while (taker.openQty() > 0 && !opposite.isEmpty()) {
                Map.Entry<Long, List<RefOrder>> best = opposite.firstEntry();
                long bestPrice = best.getKey();

                if (taker.type == OrderType.LIMIT) {
                    if (taker.side == Side.BUY && bestPrice > taker.price) break;
                    if (taker.side == Side.SELL && bestPrice < taker.price) break;
                }

                List<RefOrder> queue = best.getValue();
                RefOrder maker = queue.get(0);

                if (maker.owner.equals(taker.owner)) {
                    taker.expired = taker.openQty();
                    break;
                }

                long qty = Math.min(taker.openQty(), maker.openQty());
                trades.add(new Trade(nextTradeId++, maker.orderId, taker.orderId, maker.price, qty));
                taker.filled += qty;
                maker.filled += qty;

                if (maker.openQty() == 0) {
                    orderIndex.remove(maker.orderId);
                    queue.remove(0);
                    if (queue.isEmpty()) opposite.pollFirstEntry();
                }
            }

            if (taker.openQty() > 0) {
                if (taker.type == OrderType.MARKET) {
                    taker.expired = taker.openQty();
                } else {
                    TreeMap<Long, List<RefOrder>> side = taker.side == Side.BUY ? bidLevels : askLevels;
                    side.computeIfAbsent(taker.price, k -> new ArrayList<>()).add(taker);
                    orderIndex.put(taker.orderId, taker);
                }
            }

            return new OrderResult(orderId, null, seq, taker.status(), taker.filled,
                    taker.openQty(), taker.expired, 0, null, trades);
        }

        CancelResult cancelOrder(long orderId, String owner) {
            RefOrder order = orderIndex.get(orderId);
            if (order == null || !order.owner.equals(owner) || order.openQty() == 0) {
                return CancelResult.rejected(orderId, RejectReason.ORDER_NOT_OPEN);
            }

            long cancelledQty = order.openQty();
            order.cancelled = cancelledQty;
            orderIndex.remove(orderId);

            TreeMap<Long, List<RefOrder>> side = order.side == Side.BUY ? bidLevels : askLevels;
            List<RefOrder> queue = side.get(order.price);
            if (queue != null) {
                queue.remove(order);
                if (queue.isEmpty()) side.remove(order.price);
            }

            OrderStatus status = order.filled > 0 ? OrderStatus.FILLED : OrderStatus.CANCELLED;
            TerminationReason reason = order.filled > 0 ? TerminationReason.FULLY_FILLED : TerminationReason.CANCELLED_BY_OWNER;
            return new CancelResult(orderId, null, status, order.filled, cancelledQty, reason, null);
        }

        static class RefOrder {
            final long orderId;
            final String owner;
            final Side side;
            final OrderType type;
            final long price;
            final long initialQty;
            long filled;
            long cancelled;
            long expired;

            RefOrder(long orderId, String owner, Side side, OrderType type, long price, long qty, long seq) {
                this.orderId = orderId;
                this.owner = owner;
                this.side = side;
                this.type = type;
                this.price = price;
                this.initialQty = qty;
            }

            long openQty() { return initialQty - filled - cancelled - expired; }

            OrderStatus status() {
                if (expired > 0) return OrderStatus.EXPIRED;
                if (cancelled > 0) return filled > 0 ? OrderStatus.FILLED : OrderStatus.CANCELLED;
                if (filled == initialQty) return OrderStatus.FILLED;
                if (filled > 0) return OrderStatus.PARTIALLY_FILLED;
                return OrderStatus.OPEN;
            }
        }
    }
}
