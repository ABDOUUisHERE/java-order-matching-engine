package com.trading.runtime;

import com.trading.core.model.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class MatchingEngineTest {

    private static final Instrument ALPHA = new Instrument(
            "ALPHA-USD", 1, 1, 1, 1_000_000, 1, 1_000_000, true);
    private static final Instrument BETA = new Instrument(
            "BETA-USD", 1, 1, 1, 1_000_000, 1, 1_000_000, true);

    private MatchingEngine engine;

    @BeforeEach
    void setUp() {
        engine = new MatchingEngine(1024, 2, List.of(ALPHA, BETA));
        engine.start();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        engine.stop(5, TimeUnit.SECONDS);
    }

    @Test
    void referenceScenarioThroughDisruptor() throws Exception {
        // Step 1: Alice sells A
        OrderResult a = submitOrderSync("alice", "req-A", "ALPHA-USD", Side.SELL, OrderType.LIMIT, 10000, 5);
        assertThat(a.status()).isEqualTo(OrderStatus.OPEN);

        // Step 2: Bob sells B
        OrderResult b = submitOrderSync("bob", "req-B", "ALPHA-USD", Side.SELL, OrderType.LIMIT, 10000, 4);
        assertThat(b.status()).isEqualTo(OrderStatus.OPEN);

        // Step 3: Alice sells C
        OrderResult c = submitOrderSync("alice", "req-C", "ALPHA-USD", Side.SELL, OrderType.LIMIT, 10100, 3);
        assertThat(c.status()).isEqualTo(OrderStatus.OPEN);

        // Step 4: Chloe buys D
        OrderResult d = submitOrderSync("chloe", "req-D", "ALPHA-USD", Side.BUY, OrderType.LIMIT, 10100, 7);
        assertThat(d.status()).isEqualTo(OrderStatus.FILLED);
        assertThat(d.trades()).hasSize(2);
        assertThat(d.filledQuantity()).isEqualTo(7);

        // Step 5: Chloe buys E (MARKET)
        OrderResult e = submitOrderSync("chloe", "req-E", "ALPHA-USD", Side.BUY, OrderType.MARKET, 0, 6);
        assertThat(e.status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(e.filledQuantity()).isEqualTo(5);
        assertThat(e.expiredQuantity()).isEqualTo(1);
    }

    @Test
    void concurrentSubmitsOnTwoInstruments() throws Exception {
        int threadsPerInstrument = 4;
        int ordersPerThread = 100;
        ExecutorService executor = Executors.newFixedThreadPool(threadsPerInstrument * 2);
        CountDownLatch latch = new CountDownLatch(threadsPerInstrument * 2);
        AtomicInteger alphaCount = new AtomicInteger();
        AtomicInteger betaCount = new AtomicInteger();

        for (int t = 0; t < threadsPerInstrument; t++) {
            final int threadId = t;
            // ALPHA orders
            executor.submit(() -> {
                try {
                    for (int i = 0; i < ordersPerThread; i++) {
                        Side side = i % 2 == 0 ? Side.SELL : Side.BUY;
                        long price = 10000 + (i % 5);
                        OrderResult r = submitOrderSync("user-" + threadId, "alpha-" + threadId + "-" + i,
                                "ALPHA-USD", side, OrderType.LIMIT, price, 1);
                        if (r != null) alphaCount.incrementAndGet();
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    latch.countDown();
                }
            });
            // BETA orders
            executor.submit(() -> {
                try {
                    for (int i = 0; i < ordersPerThread; i++) {
                        Side side = i % 2 == 0 ? Side.SELL : Side.BUY;
                        long price = 20000 + (i % 5);
                        OrderResult r = submitOrderSync("user-" + threadId, "beta-" + threadId + "-" + i,
                                "BETA-USD", side, OrderType.LIMIT, price, 1);
                        if (r != null) betaCount.incrementAndGet();
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    latch.countDown();
                }
            });
        }

        assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        executor.shutdown();

        assertThat(alphaCount.get()).isEqualTo(threadsPerInstrument * ordersPerThread);
        assertThat(betaCount.get()).isEqualTo(threadsPerInstrument * ordersPerThread);
    }

    @Test
    void twoByersForOneLotNeverNegativeVolume() throws Exception {
        // Seller places 1 lot
        submitOrderSync("seller", "sell-1", "ALPHA-USD", Side.SELL, OrderType.LIMIT, 10000, 1);

        // Two buyers race for it
        CountDownLatch start = new CountDownLatch(1);
        CompletableFuture<OrderResult> buyer1 = CompletableFuture.supplyAsync(() -> {
            try {
                start.await();
                return submitOrderSync("buyer1", "buy-1", "ALPHA-USD", Side.BUY, OrderType.LIMIT, 10000, 1);
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        CompletableFuture<OrderResult> buyer2 = CompletableFuture.supplyAsync(() -> {
            try {
                start.await();
                return submitOrderSync("buyer2", "buy-2", "ALPHA-USD", Side.BUY, OrderType.LIMIT, 10000, 1);
            } catch (Exception e) { throw new RuntimeException(e); }
        });

        start.countDown();
        OrderResult r1 = buyer1.get(5, TimeUnit.SECONDS);
        OrderResult r2 = buyer2.get(5, TimeUnit.SECONDS);

        int totalFilled = (int) (r1.filledQuantity() + r2.filledQuantity());
        assertThat(totalFilled).isEqualTo(1);
    }

    @Test
    void resumesIdentifiersAndSequencesAfterRecovery() throws Exception {
        engine.stop(5, TimeUnit.SECONDS);

        engine = new MatchingEngine(1024, 2, List.of(ALPHA, BETA), 6, 5);
        for (int p = 0; p < 2; p++) {
            if (engine.getPartition(p).getBook("ALPHA-USD") != null) {
                engine.getPartition(p).restoreSymbolSequence(5);
            }
        }
        engine.start();

        OrderResult first = submitOrderSync("alice", "after-restart", "ALPHA-USD",
                Side.SELL, OrderType.LIMIT, 10000, 4);

        assertThat(first.orderId()).isEqualTo(6);
        assertThat(first.sequenceNumber()).isEqualTo(6);

        OrderResult taker = submitOrderSync("bob", "taker", "ALPHA-USD",
                Side.BUY, OrderType.LIMIT, 10000, 4);

        assertThat(taker.trades()).hasSize(1);
        assertThat(taker.trades().get(0).tradeId()).isEqualTo(5);
    }

    private OrderResult submitOrderSync(String owner, String reqId, String symbol,
                                        Side side, OrderType type, long price, long qty)
            throws InterruptedException, TimeoutException {
        OrderCommand cmd = new OrderCommand(owner, reqId, symbol, side, type, price, qty);
        CompletableFuture<OrderResult> future = new CompletableFuture<>();

        boolean published = engine.submitOrder(cmd, new ResultCallback() {
            @Override
            public void onOrderResult(OrderResult result) {
                future.complete(result);
            }
            @Override
            public void onCancelResult(CancelResult result) {}
            @Override
            public void onError(Exception e) {
                future.completeExceptionally(e);
            }
        });

        if (!published) throw new RuntimeException("Failed to publish");

        try {
            return future.get(5, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw new RuntimeException(e.getCause());
        }
    }
}
