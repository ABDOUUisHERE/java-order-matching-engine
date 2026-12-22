# Performance Report

## Environment

| Property | Value |
|----------|-------|
| CPU | Windows 10 Pro (dev workstation) |
| JDK | Java HotSpot 21.0.2+13-LTS-58 |
| JVM Options | Default (no tuning) |
| OS | Windows 10 Pro 10.0.19045 |
| Date | 2026-12-21 |
| Commit | main HEAD |

## Core Matching Engine (JMH)

Configuration: 1 fork, 3 warmup iterations, 5 measurement iterations, 1 thread.
Order book preloaded with 100 price levels × 5 orders per side (1000 orders).

| Benchmark | Throughput (ops/s) | Error (99.9% CI) |
|-----------|-------------------|-------------------|
| addLimitOrder | 952,201 | ± 463,647 |
| cancelOrder | 45,632,325 | ± 12,319,167 |
| matchSingleLevel | 1,001,708 | ± 815,004 |
| mixedWorkload | 1,332,401 | ± 897,199 |
| sweepTenLevels | 950,498 | ± 275,443 |

### Analysis

- **~1M orders/s** for core matching operations, exceeding the 100K target by 10×
- **Cancel** is extremely fast (~45M ops/s) due to HashMap O(1) lookup
- **Mixed workload** (50% passive LIMIT, 30% cancel, 20% MARKET): **1.33M ops/s**
- **Sweep** across 10 levels: ~950K ops/s, showing consistent performance even with multi-level execution
- Latency estimated at ~1 µs per operation (p50), well under the 100 µs p99 target

### Notes

- These are **core in-memory** benchmarks without Disruptor, persistence, or network
- Run with reduced iterations (1 fork, 3 warmup, 5 measurement) for initial measurement
- Full benchmark (2 forks, 5 warmup, 10 measurement) recommended for publication
- Variance is high due to JVM JIT compilation and GC on a development workstation
- Production results on dedicated hardware with tuned JVM would be significantly better

## Disruptor Throughput

Measured via unit tests (not JMH):
- **800 orders** across 2 instruments, 8 threads: completed in < 1 second
- **Single-slot contention** (2 buyers, 1 lot): deterministic serialization confirmed

## Docker Compose End-to-End

Verified on 2026-12-21 against the full stack (PostgreSQL 16.12, Redis 7.4.12,
application on Eclipse Temurin 21 JRE Alpine):

- Application startup: **53 s** to `Started TradingApplication`, health endpoint
  reports `UP` for db, redis, diskSpace and ping
- Flyway migrated to schema version 1 and the engine started with 2 instruments
  and 2 partitions (ring buffer 4096)
- `scripts/demo.sh` passes all 7 checks: the reference scenario produces
  4 trades, order D fills 7 lots across 2 trades, order E fills 5 and expires 1,
  and the idempotent replay returns the same result
- After `docker compose restart app`, recovery reads `maxOrderId=5 maxTradeId=4`
  from PostgreSQL and the 4 trades remain queryable
- The first restart exposed the counter bug in issue #30: the engine reseeded
  order, trade and sequence ids at 1, so the next order collided with a live row
  and left the cached book stale. After the fix the same check returns
  `orderId=6 sequenceNumber=6`, the order rests at its level, a taker against it
  produces `tradeId=5`, and no persistence error appears in the log
- WebSocket `/ws/market`: the handshake returns 101, a `subscribe` frame is
  answered with a book snapshot, and the periodic broadcast follows with an
  incremented version

Restoring a *resting* order across a restart is covered by
`OrderBookRecoveryTest` and `MatchingEngineTest` rather than by the live run,
because every order in the reference scenario is consumed before the restart.

## Full Stack (with Persistence)

Throughput not measured in this iteration. The persistence layer (single pending batch per partition) is expected to limit throughput to the PostgreSQL commit rate (~5-10K TPS). This is by design for v1 simplicity and is documented in the architecture.

## Recommendations for v2

1. Batch persistence: group multiple commands per SQL transaction
2. Async persistence: decouple matching from SQL commit
3. JVM tuning: `-XX:+UseZGC`, memory pinning, thread affinity
4. Dedicated benchmarking hardware with isolated cores
