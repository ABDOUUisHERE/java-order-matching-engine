# Architecture

## Module Responsibilities

```
┌─────────────────────────────────────────────────────┐
│                   trading-app                        │
│  REST API · WebSocket · Security · PostgreSQL · Redis│
│  Spring Boot application, demo UI                    │
├──────────────────────┬──────────────────────────────┤
│   matching-runtime   │        benchmarks            │
│  Disruptor RingBuffer│      JMH benchmarks          │
│  Partition routing   │    Load generator             │
│  Sequence management │                               │
├──────────────────────┴──────────────────────────────┤
│                  matching-core                       │
│  Pure Java domain: no network, no I/O                │
│  Order, Trade, OrderBook, matching rules             │
│  Validation, invariant checks                        │
└─────────────────────────────────────────────────────┘
```

## Data Flow

1. **HTTP producer** validates input, converts decimal prices to ticks via `BigDecimal`, and publishes an event to the Disruptor `RingBuffer` (multi-producer, non-blocking try-publish).
2. **Disruptor** routes by symbol hash to a stable partition. Each partition has a **single-writer consumer** thread owning one or more `OrderBook` instances.
3. The **matching engine** executes price-time priority matching entirely in memory. No network call, disk I/O, or logging on the hot path.
4. Matching results (order state changes, trades) are passed to a **persistence writer** via a bounded queue. One SQL transaction per batch commits commands, orders, trades, and outbox events atomically.
5. After SQL commit, results are **confirmed**: the REST response is sent, Redis cache is updated, and WebSocket events are broadcast.

## SQL Commit Boundary

All state changes from a single command are written in one `INSERT/UPDATE` transaction:
- `commands` row with result
- `orders` rows (new or updated)
- `trades` rows
- `outbox` event rows

This guarantees that a client reading after a successful response sees consistent state. On SQL failure or uncertain commit, the partition halts, discards speculative state, and replays from the durable journal.

## Sequence Design

- **Global admission sequence**: assigned by the Disruptor RingBuffer cursor. Monotonically increasing across all instruments.
- **Per-symbol sequence**: assigned by the partition consumer. Orders within a symbol are numbered contiguously. Gaps indicate commands that were validated but not admitted (rejected at the book level, e.g., cancel of non-existent order).
- **Trade sequence**: per-symbol, monotonically increasing. Used for WebSocket versioning.

## Data Structure Costs

| Operation | Structure | Cost |
|-----------|-----------|------|
| Best bid/ask | `TreeMap.firstEntry()` | O(log N) where N = price levels |
| Add order at price | `TreeMap.computeIfAbsent` + `LinkedList.addLast` | O(log N) + O(1) |
| Match at best | `TreeMap.firstEntry` + `LinkedList.peekFirst` | O(log N) + O(1) |
| Remove filled order | `LinkedList.removeFirst` | O(1) |
| Cancel by orderId | `HashMap.get` + `LinkedList.remove(Object)` | O(1) + O(K) where K = orders at that price |
| Remove empty level | `TreeMap.remove` | O(log N) |

**Note on cancel cost**: Removing the last order from a price level is O(1) for the LinkedList removal but O(log N) for the TreeMap cleanup. For mid-queue cancellation, LinkedList.remove(Object) is O(K) where K is the number of orders at that price level. A doubly-linked list with direct node references would achieve O(1) but adds complexity; the LinkedList approach is chosen for v1 simplicity.

## Recovery Rules

1. On startup, read all `commands` ordered by `(symbol, sequence)`.
2. Rebuild each `OrderBook` by replaying order placements and cancellations.
3. Restored orders keep their original `orderId`, `sequenceNumber`, and `createdAt`.
4. Replay produces no new trades and emits no WebSocket notifications.
5. Verify journal continuity: no sequence gaps within a symbol.
6. Resume pending outbox events (those with `sent = false`).
7. Only after successful recovery does the engine accept new commands.

## Design Decisions

- **Prices as `long` ticks**: 1 tick = 0.01 USD. Eliminates floating-point errors. All arithmetic is integer.
- **GTC for LIMIT, IOC for MARKET**: Simplest time-in-force model for v1. No GTD, FOK, or AON.
- **Self-trade prevention by expiry**: When the best maker belongs to the taker's owner, the taker remainder is expired. The maker stays intact. Prior fills from other makers are kept.
- **Single pending batch per partition**: Simplifies the persistence pipeline at the cost of throughput. The matching thread blocks until the previous batch is confirmed. The impact is measured separately in benchmarks.
