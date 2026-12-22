# Java Order Matching Engine

A high-performance order matching engine built with Java 21, LMAX Disruptor, Spring Boot, PostgreSQL, Redis, and WebSocket.

## Architecture

```
┌─────────────────────────────────────────────────────┐
│                   trading-app                        │
│  REST API · WebSocket · Security · PostgreSQL · Redis│
├──────────────────────┬──────────────────────────────┤
│   matching-runtime   │        benchmarks            │
│  LMAX Disruptor      │      JMH benchmarks          │
│  Partition routing   │    Load generator             │
├──────────────────────┴──────────────────────────────┤
│                  matching-core                       │
│  Pure Java domain: Order, Trade, OrderBook           │
│  Price-time priority matching, no I/O on hot path    │
└─────────────────────────────────────────────────────┘
```

## Features

- **Price-time priority** order book with LIMIT (GTC) and MARKET (IOC) orders
- **LMAX Disruptor** ring buffer for low-latency concurrent processing
- **Multi-partition** matching with stable symbol routing
- **Self-trade prevention**: expire taker remainder when matching own order
- **Idempotent** order and cancel operations via `Idempotency-Key` header
- **Transactional persistence** to PostgreSQL with Flyway migrations
- **Redis cache** for order book snapshots with graceful degradation
- **Real-time WebSocket** market data streaming
- **Demo UI** with order book visualization, trading form, and account switching
- **JMH benchmarks** for core matching engine performance
- **Docker Compose** for one-command deployment

## Quick Start

### Prerequisites

- Java 21
- Docker & Docker Compose
- Git

### Run with Docker Compose

```bash
git clone https://github.com/ABDOUUisHERE/java-order-matching-engine.git
cd java-order-matching-engine
./mvnw -B package -pl trading-app -am -DskipTests
docker compose up --build -d
```

The runtime image copies the JAR built in the previous step, so build
the application before starting the stack. If port 8080 is taken, publish
on another one with `APP_PORT=8090 docker compose up -d`.

Open http://localhost:8080 for the demo UI.

### Run the Demo Script

```bash
bash scripts/demo.sh http://localhost:8080
```

### Build and Test Locally

```bash
./mvnw -B verify
```

### Run Benchmarks

```bash
./mvnw -B package -pl benchmarks -am -DskipTests
java -jar benchmarks/target/benchmarks.jar
```

## API

### Authentication

Use Bearer tokens for demo accounts:
- Alice: `demo-token-alice`
- Bob: `demo-token-bob`
- Chloe: `demo-token-chloe`

### Endpoints

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | /api/v1/instruments | No | List instruments |
| POST | /api/v1/orders | Yes | Place order (Idempotency-Key required) |
| DELETE | /api/v1/orders/{id} | Yes | Cancel order (Idempotency-Key required) |
| GET | /api/v1/orders/{id} | Yes | Get order details |
| GET | /api/v1/orders | Yes | List own orders (paginated) |
| GET | /api/v1/commands/{requestId} | Yes | Get command result |
| GET | /api/v1/books/{symbol} | No | Order book snapshot |
| GET | /api/v1/trades | No | Recent trades |

### Example: Place a Limit Order

```bash
curl -X POST http://localhost:8080/api/v1/orders \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer demo-token-alice" \
  -H "Idempotency-Key: my-unique-key" \
  -d '{"symbol":"ALPHA-USD","side":"SELL","type":"LIMIT","price":"100.00","quantity":5}'
```

### WebSocket

Connect to `ws://localhost:8080/ws/market` and subscribe:

```json
{"op":"subscribe","symbol":"ALPHA-USD","depth":20}
```

## Demo Scenario

The reference scenario from the specification:

| Step | Command | Expected Trades | Remaining Asks |
|------|---------|----------------|----------------|
| 1 | Alice sells 5 @ 100.00 | None | A×5 |
| 2 | Bob sells 4 @ 100.00 | None | A×5, B×4 |
| 3 | Alice sells 3 @ 101.00 | None | A×5, B×4, C×3 |
| 4 | Chloe buys 7 LIMIT @ 101.00 | 5@100.00(A), 2@100.00(B) | B×2, C×3 |
| 5 | Chloe buys 6 MARKET | 2@100.00(B), 3@101.00(C) | Empty |

## Recovery

On restart, the engine:
1. Loads instruments from PostgreSQL
2. Rebuilds order books from persisted open orders
3. Resumes with consistent state — no duplicate trades

## Project Structure

```
├── matching-core/      # Pure Java domain (no dependencies)
├── matching-runtime/   # LMAX Disruptor integration
├── trading-app/        # Spring Boot application
├── benchmarks/         # JMH performance benchmarks
├── docs/               # Architecture, performance docs
├── scripts/            # Demo and utility scripts
└── compose.yaml        # Docker Compose for full stack
```

## Technology Stack

| Component | Version |
|-----------|---------|
| Java | 21 |
| Spring Boot | 3.4.1 |
| LMAX Disruptor | 4.0.0 |
| PostgreSQL | 16 |
| Redis | 7 |
| Flyway | 10.22.0 |
| JUnit 5 | 5.11.4 |
| JMH | 1.37 |

## License

MIT
