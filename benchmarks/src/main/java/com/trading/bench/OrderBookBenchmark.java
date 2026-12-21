package com.trading.bench;

import com.trading.core.book.OrderBook;
import com.trading.core.model.*;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

import java.time.Instant;
import java.util.Random;
import java.util.concurrent.TimeUnit;

@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@State(Scope.Thread)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 10, time = 1)
@Fork(2)
public class OrderBookBenchmark {

    private static final Instrument INSTRUMENT = new Instrument(
            "BENCH-USD", 1, 1, 1, 1_000_000, 1, 1_000_000, true);

    private OrderBook book;
    private long seq;
    private long cancelId;
    private Random rng;

    @Setup(Level.Iteration)
    public void setup() {
        book = new OrderBook(INSTRUMENT, 1, 1);
        seq = 0;
        rng = new Random(42);

        // Preload 100 levels each side
        for (int i = 0; i < 100; i++) {
            long bidPrice = 10000 - i;
            long askPrice = 10001 + i;
            for (int j = 0; j < 5; j++) {
                book.placeOrder(new OrderCommand("maker", "setup-b-" + i + "-" + j, "BENCH-USD",
                        Side.BUY, OrderType.LIMIT, bidPrice, 10), ++seq, Instant.now());
                book.placeOrder(new OrderCommand("maker", "setup-a-" + i + "-" + j, "BENCH-USD",
                        Side.SELL, OrderType.LIMIT, askPrice, 10), ++seq, Instant.now());
            }
        }
        cancelId = seq / 2;
    }

    @Benchmark
    public void addLimitOrder(Blackhole bh) {
        long price = 9500 + rng.nextInt(1000);
        Side side = rng.nextBoolean() ? Side.BUY : Side.SELL;
        bh.consume(book.placeOrder(new OrderCommand("taker", "bench-" + (++seq), "BENCH-USD",
                side, OrderType.LIMIT, price, 1), seq, Instant.now()));
    }

    @Benchmark
    public void cancelOrder(Blackhole bh) {
        bh.consume(book.cancelOrder(cancelId++, "maker"));
    }

    @Benchmark
    public void matchSingleLevel(Blackhole bh) {
        bh.consume(book.placeOrder(new OrderCommand("taker", "match-" + (++seq), "BENCH-USD",
                Side.BUY, OrderType.LIMIT, 10001, 1), seq, Instant.now()));
    }

    @Benchmark
    public void sweepTenLevels(Blackhole bh) {
        bh.consume(book.placeOrder(new OrderCommand("taker", "sweep-" + (++seq), "BENCH-USD",
                Side.BUY, OrderType.LIMIT, 10010, 50), seq, Instant.now()));
    }

    @Benchmark
    public void mixedWorkload(Blackhole bh) {
        int roll = rng.nextInt(100);
        if (roll < 50) {
            // 50% passive LIMIT
            long price = rng.nextBoolean() ? (9500 + rng.nextInt(500)) : (10500 + rng.nextInt(500));
            Side side = price < 10000 ? Side.BUY : Side.SELL;
            bh.consume(book.placeOrder(new OrderCommand("taker", "mix-" + (++seq), "BENCH-USD",
                    side, OrderType.LIMIT, price, 1), seq, Instant.now()));
        } else if (roll < 80) {
            // 30% cancel
            bh.consume(book.cancelOrder(cancelId++, "maker"));
        } else {
            // 20% MARKET
            Side side = rng.nextBoolean() ? Side.BUY : Side.SELL;
            bh.consume(book.placeOrder(new OrderCommand("taker", "mkt-" + (++seq), "BENCH-USD",
                    side, OrderType.MARKET, 0, 1 + rng.nextInt(5)), seq, Instant.now()));
        }
    }
}
