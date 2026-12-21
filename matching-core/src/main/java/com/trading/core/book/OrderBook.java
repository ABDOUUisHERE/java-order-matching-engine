package com.trading.core.book;

import com.trading.core.model.*;

import java.util.*;

public final class OrderBook {

    private final Instrument instrument;
    private final NavigableMap<Long, PriceLevel> bids = new TreeMap<>(Comparator.reverseOrder());
    private final NavigableMap<Long, PriceLevel> asks = new TreeMap<>();
    private final Map<Long, Order> orderIndex = new HashMap<>();

    private long nextOrderId;
    private long nextTradeId;

    public OrderBook(Instrument instrument, long startOrderId, long startTradeId) {
        this.instrument = instrument;
        this.nextOrderId = startOrderId;
        this.nextTradeId = startTradeId;
    }

    public OrderResult placeOrder(OrderCommand cmd, long sequenceNumber, java.time.Instant now) {
        long orderId = nextOrderId++;
        Order taker = new Order(orderId, cmd.owner(), cmd.symbol(), cmd.side(), cmd.type(),
                cmd.price(), cmd.quantity(), sequenceNumber, now);

        List<Trade> trades = match(taker);

        if (taker.isOpen()) {
            if (taker.type() == OrderType.MARKET) {
                taker.expire(TerminationReason.MARKET_NO_LIQUIDITY);
            } else {
                addToBook(taker);
            }
        }

        return OrderResult.from(taker, trades);
    }

    public CancelResult cancelOrder(long orderId, String owner) {
        Order order = orderIndex.get(orderId);
        if (order == null || !order.owner().equals(owner)) {
            return CancelResult.rejected(orderId, RejectReason.ORDER_NOT_OPEN);
        }
        if (!order.isOpen()) {
            return CancelResult.rejected(orderId, RejectReason.ORDER_NOT_OPEN);
        }

        removeFromBook(order);
        order.cancel();
        return CancelResult.success(order);
    }

    private List<Trade> match(Order taker) {
        List<Trade> trades = new ArrayList<>();
        NavigableMap<Long, PriceLevel> oppositeSide = taker.side() == Side.BUY ? asks : bids;

        while (taker.isOpen() && !oppositeSide.isEmpty()) {
            Map.Entry<Long, PriceLevel> bestEntry = oppositeSide.firstEntry();
            long bestPrice = bestEntry.getKey();

            if (taker.type() == OrderType.LIMIT) {
                if (taker.side() == Side.BUY && bestPrice > taker.price()) break;
                if (taker.side() == Side.SELL && bestPrice < taker.price()) break;
            }

            PriceLevel level = bestEntry.getValue();
            Order maker = level.peekFirst();

            if (maker.owner().equals(taker.owner())) {
                taker.expire(TerminationReason.SELF_TRADE_PREVENTED);
                break;
            }

            long tradeQty = Math.min(taker.openQuantity(), maker.openQuantity());
            long tradePrice = maker.price();

            Trade trade = new Trade(nextTradeId++, maker.orderId(), taker.orderId(), tradePrice, tradeQty);
            trades.add(trade);

            taker.fill(tradeQty);
            maker.fill(tradeQty);
            level.decrementQuantity(tradeQty);

            if (!maker.isOpen()) {
                orderIndex.remove(maker.orderId());
                level.removeOrder(maker);
                if (level.isEmpty()) {
                    oppositeSide.pollFirstEntry();
                }
            }
        }

        return trades;
    }

    private void addToBook(Order order) {
        NavigableMap<Long, PriceLevel> side = order.side() == Side.BUY ? bids : asks;
        PriceLevel level = side.computeIfAbsent(order.price(), PriceLevel::new);
        level.addOrder(order);
        orderIndex.put(order.orderId(), order);
    }

    private void removeFromBook(Order order) {
        NavigableMap<Long, PriceLevel> side = order.side() == Side.BUY ? bids : asks;
        PriceLevel level = side.get(order.price());
        if (level != null) {
            level.removeOrder(order);
            if (level.isEmpty()) {
                side.remove(order.price());
            }
        }
        orderIndex.remove(order.orderId());
    }

    public void restoreOrder(Order order) {
        if (order.isOpen()) {
            addToBook(order);
        }
    }

    public Optional<Long> bestBid() {
        return bids.isEmpty() ? Optional.empty() : Optional.of(bids.firstKey());
    }

    public Optional<Long> bestAsk() {
        return asks.isEmpty() ? Optional.empty() : Optional.of(asks.firstKey());
    }

    public NavigableMap<Long, PriceLevel> bids() { return Collections.unmodifiableNavigableMap(bids); }
    public NavigableMap<Long, PriceLevel> asks() { return Collections.unmodifiableNavigableMap(asks); }
    public Instrument instrument() { return instrument; }
    public Order getOrder(long orderId) { return orderIndex.get(orderId); }
    public int orderCount() { return orderIndex.size(); }

    public void checkInvariants() {
        if (!bids.isEmpty() && !asks.isEmpty()) {
            if (bids.firstKey() >= asks.firstKey()) {
                throw new IllegalStateException("Crossed book: best bid " + bids.firstKey() + " >= best ask " + asks.firstKey());
            }
        }
        for (var entry : bids.entrySet()) {
            checkLevelInvariant(entry.getValue());
        }
        for (var entry : asks.entrySet()) {
            checkLevelInvariant(entry.getValue());
        }
    }

    private void checkLevelInvariant(PriceLevel level) {
        long sum = 0;
        for (Order o : level) {
            if (!o.isOpen()) throw new IllegalStateException("Non-open order " + o.orderId() + " in book");
            sum += o.openQuantity();
            if (o.initialQuantity() != o.filledQuantity() + o.openQuantity() + o.cancelledQuantity() + o.expiredQuantity()) {
                throw new IllegalStateException("Quantity invariant violated for order " + o.orderId());
            }
        }
        if (sum != level.totalQuantity()) {
            throw new IllegalStateException("Level total " + level.totalQuantity() + " != sum " + sum);
        }
    }
}
