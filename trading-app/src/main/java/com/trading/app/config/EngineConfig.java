package com.trading.app.config;

import com.trading.app.persistence.TradingRepository;
import com.trading.core.model.Instrument;
import com.trading.core.model.Order;
import com.trading.core.model.OrderStatus;
import com.trading.core.model.Side;
import com.trading.core.model.OrderType;
import com.trading.runtime.MatchingEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Configuration
public class EngineConfig {

    private static final Logger log = LoggerFactory.getLogger(EngineConfig.class);

    @Value("${engine.ring-buffer-size:4096}")
    private int ringBufferSize;

    @Value("${engine.partition-count:2}")
    private int partitionCount;

    private MatchingEngine engine;

    @Bean
    public MatchingEngine matchingEngine(TradingRepository repository) {
        List<Instrument> instruments = repository.loadInstruments();
        if (instruments.isEmpty()) {
            log.warn("No instruments found, using defaults");
            instruments = List.of(
                    new Instrument("ALPHA-USD", 1, 1, 1, 1_000_000, 1, 1_000_000, true),
                    new Instrument("BETA-USD", 1, 1, 1, 1_000_000, 1, 1_000_000, true));
        }

        long maxOrderId = repository.getMaxOrderId();
        long maxTradeId = repository.getMaxTradeId();
        log.info("Recovery: maxOrderId={}, maxTradeId={}", maxOrderId, maxTradeId);

        engine = new MatchingEngine(ringBufferSize, partitionCount, instruments,
                maxOrderId + 1, maxTradeId + 1);

        for (Instrument inst : instruments) {
            List<Map<String, Object>> openOrders = repository.loadOrdersForRecovery(inst.symbol());
            for (Map<String, Object> row : openOrders) {
                long orderId = ((Number) row.get("id")).longValue();
                String owner = (String) row.get("owner");
                Side side = Side.valueOf((String) row.get("side"));
                OrderType type = OrderType.valueOf((String) row.get("order_type"));
                Long price = row.get("price") != null ? ((Number) row.get("price")).longValue() : 0;
                long initialQty = ((Number) row.get("initial_quantity")).longValue();
                long filledQty = ((Number) row.get("filled_quantity")).longValue();
                long seqNum = ((Number) row.get("sequence_number")).longValue();
                Instant createdAt = ((java.sql.Timestamp) row.get("created_at")).toInstant();

                Order order = new Order(orderId, owner, inst.symbol(), side, type, price, initialQty, seqNum, createdAt);
                for (long f = 0; f < filledQty; f++) {
                    order.fill(1);
                }

                for (int p = 0; p < partitionCount; p++) {
                    var partition = engine.getPartition(p);
                    var book = partition.getBook(inst.symbol());
                    if (book != null) {
                        book.restoreOrder(order);
                        break;
                    }
                }
            }
            long maxSequence = repository.getMaxSequenceForSymbol(inst.symbol());
            for (int p = 0; p < partitionCount; p++) {
                var partition = engine.getPartition(p);
                if (partition.getBook(inst.symbol()) != null) {
                    partition.restoreSymbolSequence(maxSequence);
                    break;
                }
            }

            log.info("Recovered {} open orders for {}, sequence resumes at {}",
                    openOrders.size(), inst.symbol(), maxSequence + 1);
        }

        engine.start();
        log.info("Matching engine started with {} instruments", instruments.size());
        return engine;
    }

    @PreDestroy
    public void shutdown() {
        if (engine != null && engine.isRunning()) {
            try {
                log.info("Shutting down matching engine...");
                engine.stop(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Engine shutdown interrupted");
            }
        }
    }
}
